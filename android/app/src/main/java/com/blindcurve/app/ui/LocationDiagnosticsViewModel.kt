package com.blindcurve.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.blindcurve.app.domain.DiagnosticsSession
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.LocationTracker

internal class LocationDiagnosticsViewModel(
    tracker: LocationTracker,
    nowNanos: () -> Long,
) : ViewModel() {
    private val session = DiagnosticsSession(viewModelScope, tracker, nowNanos)
    val diagnostics = session.diagnostics

    fun start(access: LocationAccess) = session.start(access)
    fun stop() = session.stop()
}
