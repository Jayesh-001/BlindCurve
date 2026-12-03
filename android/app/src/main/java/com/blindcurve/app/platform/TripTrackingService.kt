package com.blindcurve.app.platform

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.location.LocationManagerCompat
import com.blindcurve.app.MainActivity
import com.blindcurve.app.R
import com.blindcurve.app.domain.GpsStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.LocationFix
import com.blindcurve.app.domain.InternetStatus
import com.blindcurve.app.domain.TripEndReason
import com.blindcurve.app.domain.TripStatus
import com.blindcurve.app.domain.bend.WarningSession
import com.blindcurve.app.domain.bend.HazardBundle
import com.blindcurve.app.remote.AdmittedRegion
import com.blindcurve.app.remote.BackendRuntime
import com.blindcurve.app.remote.RegionScope
import com.blindcurve.app.remote.contents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TripTrackingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val session get() = TripRuntime.session
    private var owner: String? = null
    private var tracking: Job? = null
    private var warningWatchdog: Job? = null
    private var hazardPolling: Job? = null
    private var mqttTracking: Job? = null
    private var warnings: WarningSession? = null
    private var promoted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(SESSION_ID)
        if (intent?.action == END && id != null && id == owner) {
            session.requestStop(id)
            BackendRuntime.get(applicationContext).mqttBench.stop(id)
            return START_NOT_STICKY
        }
        if (owner != null) return START_NOT_STICKY
        val current = session.state.value
        if (intent?.action != START || id == null || current.id != id || !current.ownsLocation) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        owner = id
        val access = LocationAccess.fromGrants(
            fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PERMISSION_GRANTED,
            coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PERMISSION_GRANTED,
        )
        val manager = getSystemService(LocationManager::class.java)
        val unavailable = when {
            !access.canTrack -> TripEndReason.PERMISSION_REVOKED
            manager == null || !LocationManagerCompat.isLocationEnabled(manager) -> TripEndReason.LOCATION_DISABLED
            else -> null
        }
        if (unavailable != null) {
            failStart(id, unavailable)
            return START_NOT_STICKY
        }

        try {
            val notificationManager = checkNotNull(getSystemService(NotificationManager::class.java))
            notificationManager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Trip tracking", NotificationManager.IMPORTANCE_LOW),
            )
            val initial = notification(id, "Starting trip tracking")
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIFICATION_ID, initial)
            }
            promoted = true
        } catch (_: SecurityException) {
            failStart(id, TripEndReason.START_FAILED)
            return START_NOT_STICKY
        } catch (_: IllegalStateException) {
            failStart(id, TripEndReason.START_FAILED)
            return START_NOT_STICKY
        }

        if (!session.promoted(id)) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val backend = BackendRuntime.get(applicationContext)
        val hazardSync = backend.hazards
        if (backend.mqttBench.configured) {
            mqttTracking = scope.launch {
                backend.mqttBench.trackTrip(id) {
                    val trip = session.state.value
                    trip.id == id && trip.tracking &&
                        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PERMISSION_GRANTED &&
                        manager?.let(LocationManagerCompat::isLocationEnabled) == true
                }
            }
        }
        val warningSession = WarningSession(
            null, null,
            SystemClock::elapsedRealtimeNanos, TripRuntime.warnings,
        ) {
            val trip = session.state.value
            trip.id == id && trip.tracking &&
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PERMISSION_GRANTED &&
                manager?.let(LocationManagerCompat::isLocationEnabled) == true
        }
        warnings = warningSession
        val input = TripWarningInput(warningSession, { OfflineAdvisoryAudio(applicationContext) }, hazardSync::eligible)
        warningWatchdog = scope.launch {
            launch {
                input.bundled = withContext(Dispatchers.IO) { BendHazardRepository(applicationContext).forTrip() }
                input.update()
            }
            launch { hazardSync.updates.collect { input.update() } }
            while (true) {
                hazardSync.expire(SystemClock.elapsedRealtimeNanos())
                input.update()
                warningSession.tick()
                delay(100)
            }
        }
        hazardPolling = scope.launch {
            launch {
                getSystemService(ConnectivityManager::class.java)?.internetStatus()?.collect {
                    if (it == InternetStatus.ONLINE) hazardSync.poll(reconnected = true)
                }
            }
            while (true) {
                hazardSync.poll()
                delay(60_000)
            }
        }
        tracking = scope.launch {
            try {
                val tracker = TripRuntime.tracker(applicationContext)
                session.track(id, access, tracker, intervalMillis = 200, onWarningFix = input::observe)
                session.requestStop(id, TripEndReason.TRACKING_FAILED)
            } catch (error: CancellationException) {
                throw error
            } catch (_: RuntimeException) {
                session.requestStop(id, TripEndReason.TRACKING_FAILED)
            }
        }
        scope.launch {
            var lastText: String? = null
            session.state.collect { state ->
                if (state.id != id) return@collect
                if (state.status == TripStatus.STOPPING) {
                    stopMqtt()
                    stopWarnings()
                    updateNotification(id, "Ending trip tracking")
                    tracking?.cancelAndJoin()
                    if (TripRuntime.hasUnconfirmedRemoval()) session.markCleanupUnconfirmed(id)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else if (state.tracking) {
                    val label = when (state.gps.status) {
                        GpsStatus.AVAILABLE -> "Trip active · GPS available"
                        GpsStatus.WAITING, GpsStatus.CACHED -> "Trip active · waiting for GPS"
                        else -> "Trip active · GPS degraded or unavailable"
                    }
                    if (label != lastText) {
                        lastText = label
                        updateNotification(id, label)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopMqtt()
        stopWarnings()
        val cleanupInterrupted = tracking?.isCompleted == false || TripRuntime.hasUnconfirmedRemoval()
        scope.cancel()
        if (promoted) stopForeground(STOP_FOREGROUND_REMOVE)
        owner?.let {
            if (cleanupInterrupted) session.markCleanupUnconfirmed(it)
            session.finish(it, TripEndReason.SERVICE_STOPPED)
        }
        super.onDestroy()
    }

    private fun stopWarnings() {
        warningWatchdog?.cancel()
        hazardPolling?.cancel()
        warnings?.close()
        warnings = null
    }

    private fun stopMqtt() {
        if (mqttTracking == null) return
        owner?.let(BackendRuntime.get(applicationContext).mqttBench::stop)
        mqttTracking?.cancel()
        mqttTracking = null
    }

    private fun failStart(id: String, reason: TripEndReason) {
        session.requestStop(id, reason)
        stopSelf()
    }

    private fun updateNotification(id: String, label: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PERMISSION_GRANTED
        ) return
        try {
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification(id, label))
        } catch (_: SecurityException) {
            // Notification access can change independently of location access.
        }
    }

    private fun notification(id: String, label: String): Notification {
        val open = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val openApp = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE)
        val end = PendingIntent.getService(this, 0, intent(this, END, id), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_trip_tracking)
            .setContentTitle("BlindCurve trip tracking")
            .setContentText(label)
            .setContentIntent(openApp)
            .addAction(Notification.Action.Builder(null, "End trip", end).build())
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .build()
    }

    internal companion object {
        const val START = "com.blindcurve.app.trip.START"
        private const val END = "com.blindcurve.app.trip.END"
        private const val SESSION_ID = "trip_session_id"
        const val CHANNEL_ID = "trip_tracking"
        private const val NOTIFICATION_ID = 1

        fun intent(context: Context, action: String, id: String): Intent =
            Intent(context, TripTrackingService::class.java).setAction(action)
                .setData(Uri.fromParts("blindcurve-trip", id, null))
                .putExtra(SESSION_ID, id)
    }
}

private class TripWarningInput(
    private val warnings: WarningSession,
    private val audio: () -> OfflineAdvisoryAudio,
    private val eligible: (Long) -> AdmittedRegion?,
) {
    var bundled: HazardBundle? = null
    private var active: AdmittedRegion? = null
    private var local: HazardBundle? = null
    private var remoteManaged = false

    fun update() {
        val next = eligible(SystemClock.elapsedRealtimeNanos())?.takeIf { it.snapshot.includesVerifiedMatchingContext }
        if (next != null) remoteManaged = true
        val fallback = bundled.takeUnless { remoteManaged }
        if (next === active && fallback === local) return
        val contents = next?.contents()
        val contentsChanged = active?.contents() != contents || local !== fallback
        val old = active?.contents()
        val unchangedZones = if (old != null && contents != null && old.owner == contents.owner && old.scope == contents.scope) {
            old.revisions.filter { (id, revision) -> contents.revisions[id] == revision }.keys
        } else emptySet()
        active = next
        local = fallback
        warnings.useDataset(next?.snapshot?.bundle ?: fallback, next?.deadlineNanos, contentsChanged, {
            contents == null || eligible(SystemClock.elapsedRealtimeNanos())?.contents() == contents
        }, audio, unchangedZones)
    }

    fun observe(fix: LocationFix?) {
        update()
        val region = active?.snapshot?.scope
        warnings.observe(fix?.takeIf { region == null || region.contains(it) })
    }
}

private fun RegionScope.contains(fix: LocationFix): Boolean {
    val points = floatArrayOf(0f)
    android.location.Location.distanceBetween(latitude, longitude, fix.position.latitude, fix.position.longitude, points)
    val accuracy = fix.horizontalAccuracyMeters ?: return false
    return points[0] + accuracy <= radiusMeters
}
