package com.blindcurve.app.domain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

internal class DiagnosticsSession(
    scope: CoroutineScope,
    private val tracker: LocationTracker,
    private val nowNanos: () -> Long,
    private val config: DiagnosticsConfig = DiagnosticsConfig(),
) {
    private class Request(val access: LocationAccess, val startedAtNanos: Long)

    private val request = MutableStateFlow<Request?>(null)
    private val state = MutableStateFlow(GpsDiagnostics())
    val diagnostics = state.asStateFlow()

    init {
        scope.launch {
            request.collectLatest { active ->
                if (active == null) return@collectLatest
                coroutineScope {
                    val assessment = FixAssessment(active.startedAtNanos, active.access, config)
                    launch {
                        while (true) {
                            delay(config.refreshMillis)
                            if (request.value === active) state.value = assessment.snapshot(nowNanos())
                        }
                    }
                    tracker.observations(active.access, config.intervalMillis).collect { observation ->
                        if (request.value !== active) return@collect
                        if (observation == LocationObservation.Status(ProviderStatus.PERMISSION_CHANGED)) {
                            request.value = null
                            state.value = GpsDiagnostics(status = GpsStatus.PERMISSION_CHANGED)
                        } else {
                            val now = nowNanos()
                            assessment.ingest(observation, now)
                            state.value = assessment.snapshot(now)
                        }
                    }
                }
            }
        }
    }

    fun start(access: LocationAccess) {
        if (!access.canTrack || request.value != null) return
        state.value = GpsDiagnostics(status = GpsStatus.WAITING, active = true)
        request.value = Request(access, nowNanos())
    }

    fun stop() {
        request.value = null
        state.value = GpsDiagnostics()
    }
}
