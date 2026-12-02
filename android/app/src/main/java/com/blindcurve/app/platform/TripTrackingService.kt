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
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.location.LocationManagerCompat
import com.blindcurve.app.MainActivity
import com.blindcurve.app.R
import com.blindcurve.app.domain.GpsStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.TripEndReason
import com.blindcurve.app.domain.TripStatus
import com.blindcurve.app.domain.bend.WarningSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class TripTrackingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val session get() = TripRuntime.session
    private var owner: String? = null
    private var tracking: Job? = null
    private var warningWatchdog: Job? = null
    private var warnings: WarningSession? = null
    private var promoted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(SESSION_ID)
        if (intent?.action == END && id != null && id == owner) {
            session.requestStop(id)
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

        val hazardData = BendHazardRepository(applicationContext).forTrip()
        val warningSession = WarningSession(
            hazardData, hazardData?.let { OfflineAdvisoryAudio(applicationContext) },
            SystemClock::elapsedRealtimeNanos, TripRuntime.warnings,
        ) {
            val trip = session.state.value
            trip.id == id && trip.tracking &&
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PERMISSION_GRANTED &&
                manager?.let(LocationManagerCompat::isLocationEnabled) == true
        }
        warnings = warningSession
        if (hazardData != null) {
            warningWatchdog = scope.launch {
                while (true) {
                    warningSession.tick()
                    delay(100)
                }
            }
        }
        tracking = scope.launch {
            try {
                val tracker = TripRuntime.tracker(applicationContext)
                if (hazardData == null) session.track(id, access, tracker)
                else session.track(id, access, tracker, intervalMillis = 200, onWarningFix = warningSession::observe)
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
        warnings?.close()
        warnings = null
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
