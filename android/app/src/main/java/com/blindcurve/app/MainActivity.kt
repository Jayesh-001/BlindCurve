package com.blindcurve.app

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.blindcurve.app.domain.GpsStatus
import com.blindcurve.app.domain.InternetStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.platform.AdvisoryAudioPreference
import com.blindcurve.app.platform.TripRuntime
import com.blindcurve.app.platform.TripTrackingService
import com.blindcurve.app.platform.internetStatus
import com.blindcurve.app.remote.BackendRuntime
import com.blindcurve.app.ui.BlindCurveApp
import com.blindcurve.app.ui.LocationDiagnosticsViewModel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private lateinit var diagnostics: LocationDiagnosticsViewModel
    private var locationAccess by mutableStateOf(LocationAccess.NONE)
    private var tripNotificationsVisible by mutableStateOf(true)
    private var audioEnabled by mutableStateOf(true)
    private var resumed = false
    private var startAfterPermission = false
    private val requestTripNotifications = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { refreshTripNotificationAccess() }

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
        audioEnabled = AdvisoryAudioPreference.enabled(this)
        diagnostics = ViewModelProvider(this, viewModelFactory {
            initializer {
                LocationDiagnosticsViewModel(TripRuntime.diagnostics(applicationContext))
            }
        })[LocationDiagnosticsViewModel::class.java]
        refreshLocationAccess()
        val connectivity = getSystemService(ConnectivityManager::class.java)?.internetStatus()
            ?: flowOf(InternetStatus.UNAVAILABLE)
        var backend by mutableStateOf(BackendRuntime.get(applicationContext))
        setContent {
            val internet by connectivity.collectAsStateWithLifecycle(InternetStatus.CHECKING)
            val gps by diagnostics.diagnostics.collectAsStateWithLifecycle()
            val trip by TripRuntime.session.state.collectAsStateWithLifecycle()
            val activeBackend = backend
            val backendStatus by activeBackend.status.collectAsStateWithLifecycle()
            LaunchedEffect(internet, activeBackend) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    while (activeBackend.http.configured) {
                        activeBackend.checkHealth()
                        delay(60_000)
                    }
                }
            }
            LaunchedEffect(gps.status) {
                if (gps.status == GpsStatus.PERMISSION_CHANGED) refreshLocationAccess()
            }
            key(activeBackend) {
                BlindCurveApp(
                    internet = internet,
                    locationAccess = locationAccess,
                    gps = gps,
                    trip = trip,
                    backendStatus = backendStatus,
                    account = activeBackend.account,
                    mqttBench = activeBackend.mqttBench,
                    lanHost = activeBackend.lanHost,
                    changeLanHost = { host ->
                        if (TripRuntime.session.state.value.ownsLocation) false
                        else BackendRuntime.setLanHost(applicationContext, host)?.let {
                            backend = it
                            true
                        } ?: false
                    },
                    audioEnabled = audioEnabled,
                    setAudioEnabled = ::updateAudioPreference,
                    debugDemoEnabled = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0,
                    tripNotificationsVisible = tripNotificationsVisible,
                    startTrip = { startTrip() },
                    startSyntheticTrip = { startTrip(synthetic = true) },
                    endTrip = TripRuntime::stop,
                    startDiagnostics = ::startDiagnostics,
                    stopDiagnostics = ::stopDiagnostics,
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
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        refreshLocationAccess()
        refreshTripNotificationAccess()
        startIfReady()
    }

    override fun onPause() {
        resumed = false
        diagnostics.stop()
        if (TripRuntime.session.state.value.synthetic) TripRuntime.stop()
        super.onPause()
    }

    private fun updateAudioPreference(enabled: Boolean) {
        audioEnabled = enabled
        AdvisoryAudioPreference.set(this, enabled)
    }

    private fun stopDiagnostics() {
        startAfterPermission = false
        diagnostics.stop()
    }

    private fun startDiagnostics() {
        if (TripRuntime.session.state.value.ownsLocation) return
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
            if (!TripRuntime.session.state.value.ownsLocation) diagnostics.start(locationAccess)
        }
    }

    private fun startTrip(synthetic: Boolean = false) {
        if (!resumed || TripRuntime.session.state.value.ownsLocation) return
        refreshLocationAccess()
        if (!locationAccess.canTrack) {
            if (locationAccess == LocationAccess.NONE) requestLocationPermissions()
            return
        }
        val preferences = getPreferences(MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 && !hasPermission(Manifest.permission.POST_NOTIFICATIONS) &&
            !preferences.getBoolean(TRIP_NOTIFICATION_REQUESTED, false)
        ) {
            preferences.edit().putBoolean(TRIP_NOTIFICATION_REQUESTED, true).apply()
            requestTripNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        startAfterPermission = false
        TripRuntime.start(this, synthetic)
    }

    private fun refreshTripNotificationAccess() {
        val manager = getSystemService(NotificationManager::class.java)
        tripNotificationsVisible = manager?.areNotificationsEnabled() == true &&
            manager.getNotificationChannel(TripTrackingService.CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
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
        const val TRIP_NOTIFICATION_REQUESTED = "trip_notification_requested"
    }
}
