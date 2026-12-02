package com.blindcurve.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.blindcurve.app.domain.GpsStatus
import com.blindcurve.app.domain.InternetStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.platform.AndroidLocationTracker
import com.blindcurve.app.platform.internetStatus
import com.blindcurve.app.ui.BlindCurveApp
import com.blindcurve.app.ui.LocationDiagnosticsViewModel
import kotlinx.coroutines.flow.flowOf

class MainActivity : ComponentActivity() {
    private lateinit var diagnostics: LocationDiagnosticsViewModel
    private var locationAccess by mutableStateOf(LocationAccess.NONE)
    private var resumed = false
    private var startAfterPermission = false

    private val requestLocation = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val allowed = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
            hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (grants.isNotEmpty()) getPreferences(MODE_PRIVATE).edit()
            .putBoolean(PREVIOUSLY_DENIED, !allowed)
            .apply()
        refreshLocationAccess()
        if (!allowed) startAfterPermission = false
        startIfReady()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        diagnostics = ViewModelProvider(this, viewModelFactory {
            initializer {
                LocationDiagnosticsViewModel(
                    AndroidLocationTracker(applicationContext),
                    SystemClock::elapsedRealtimeNanos,
                )
            }
        })[LocationDiagnosticsViewModel::class.java]
        refreshLocationAccess()
        val connectivity = getSystemService(ConnectivityManager::class.java)?.internetStatus()
            ?: flowOf(InternetStatus.UNAVAILABLE)
        setContent {
            val internet by connectivity.collectAsStateWithLifecycle(InternetStatus.CHECKING)
            val gps by diagnostics.diagnostics.collectAsStateWithLifecycle()
            LaunchedEffect(gps.status) {
                if (gps.status == GpsStatus.PERMISSION_CHANGED) refreshLocationAccess()
            }
            BlindCurveApp(
                internet = internet,
                locationAccess = locationAccess,
                gps = gps,
                startDiagnostics = ::startDiagnostics,
                stopDiagnostics = diagnostics::stop,
                requestLocation = ::requestLocationPermissions,
                openPermissionSettings = {
                    val uri = Uri.fromParts("package", packageName, null)
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
                },
                openDeviceLocationSettings = {
                    startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        refreshLocationAccess()
        startIfReady()
    }

    override fun onPause() {
        resumed = false
        diagnostics.stop()
        super.onPause()
    }

    private fun startDiagnostics() {
        refreshLocationAccess()
        when (locationAccess) {
            LocationAccess.BLOCKED -> return
            LocationAccess.NONE -> {
                startAfterPermission = true
                requestLocationPermissions()
            }
            else -> if (resumed) diagnostics.start(locationAccess)
        }
    }

    private fun requestLocationPermissions() {
        requestLocation.launch(arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ))
    }

    private fun startIfReady() {
        if (startAfterPermission && resumed && locationAccess.canTrack) {
            startAfterPermission = false
            diagnostics.start(locationAccess)
        }
    }

    private fun refreshLocationAccess() {
        val fine = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        val preferences = getPreferences(MODE_PRIVATE)
        val previouslyDenied = preferences.getBoolean(PREVIOUSLY_DENIED, false)
        if ((fine || coarse) && previouslyDenied) preferences.edit().remove(PREVIOUSLY_DENIED).apply()
        locationAccess = LocationAccess.fromGrants(
            fine = fine,
            coarse = coarse,
            previouslyDenied = previouslyDenied,
            canShowRationale = shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION) ||
                shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION),
        )
    }

    private fun hasPermission(permission: String) = checkSelfPermission(permission) == PERMISSION_GRANTED

    private companion object {
        const val PREVIOUSLY_DENIED = "foreground_location_denied"
    }
}
