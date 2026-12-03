package com.blindcurve.app.platform

import android.app.Activity
import android.content.Context
import android.location.LocationManager
import android.os.SystemClock
import androidx.core.location.LocationManagerCompat
import com.blindcurve.app.BuildConfig
import com.blindcurve.app.domain.DiagnosticsSession
import com.blindcurve.app.domain.ExclusiveLocationTracker
import com.blindcurve.app.domain.TripEndReason
import com.blindcurve.app.domain.TripSession
import com.blindcurve.app.domain.bend.WarningView
import com.blindcurve.app.domain.encounter.Encounter
import com.blindcurve.app.domain.encounter.PeerDiagnostics
import com.blindcurve.app.domain.encounter.SignedBenchPeer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow

/** Process-local ownership. Accessed from the activity and service on the main thread. */
internal object TripRuntime {
    val session = TripSession(SystemClock::elapsedRealtimeNanos, System::currentTimeMillis)
    val warnings = MutableStateFlow(WarningView())
    val syntheticEncounter = MutableStateFlow<Encounter?>(null)
    val syntheticPeerDiagnostics = MutableStateFlow<PeerDiagnostics?>(null)
    private val diagnosticsScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var diagnosticsSession: DiagnosticsSession? = null
    private var adapter: AndroidLocationTracker? = null
    private var location: ExclusiveLocationTracker? = null

    fun tracker(context: Context): ExclusiveLocationTracker {
        val existing = location
        if (existing != null) return existing
        val source = AndroidLocationTracker(context.applicationContext)
        adapter = source
        return ExclusiveLocationTracker(source).also { location = it }
    }

    fun diagnostics(context: Context): DiagnosticsSession =
        diagnosticsSession ?: DiagnosticsSession(diagnosticsScope, tracker(context), SystemClock::elapsedRealtimeNanos)
            .also { diagnosticsSession = it }

    fun hasUnconfirmedRemoval(): Boolean = adapter?.hasUnconfirmedRemoval() == true

    fun start(activity: Activity, synthetic: Boolean = false) {
        if (synthetic && (!BuildConfig.DEBUG || !SignedBenchPeer.platformAvailable())) return
        val id = session.requestStart(synthetic) ?: return
        if (synthetic) syntheticEncounter.value = null
        diagnosticsSession?.stop()
        val manager = activity.getSystemService(LocationManager::class.java)
        if (manager == null || !LocationManagerCompat.isLocationEnabled(manager)) {
            session.finish(id, TripEndReason.LOCATION_DISABLED)
            return
        }
        try {
            // The caller is a resumed activity. Service promotion is synchronous in onStartCommand.
            // A regular start lets a rejected promotion exit without an outstanding FGS deadline.
            activity.startService(TripTrackingService.intent(activity, TripTrackingService.START, id))
                ?: session.finish(id, TripEndReason.START_FAILED)
        } catch (_: IllegalStateException) {
            session.finish(id, TripEndReason.START_FAILED)
        } catch (_: SecurityException) {
            session.finish(id, TripEndReason.START_FAILED)
        }
    }

    fun stop() {
        val current = session.state.value
        current.id?.let { session.requestStop(it) }
    }
}
