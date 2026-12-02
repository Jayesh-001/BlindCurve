package com.blindcurve.app.ui

import androidx.lifecycle.ViewModel
import com.blindcurve.app.domain.DiagnosticsSession
import com.blindcurve.app.domain.LocationAccess

internal class LocationDiagnosticsViewModel(
    private val session: DiagnosticsSession,
) : ViewModel() {
    val diagnostics = session.diagnostics

    fun start(access: LocationAccess) = session.start(access)
    fun stop() = session.stop()
}
