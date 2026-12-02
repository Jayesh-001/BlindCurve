package com.blindcurve.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blindcurve.app.domain.InternetStatus
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.platform.internetStatus
import com.blindcurve.app.ui.BlindCurveApp
import kotlinx.coroutines.flow.flowOf

class MainActivity : ComponentActivity() {
    private var locationAccess by mutableStateOf(LocationAccess.NONE)
    private val requestLocation = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshLocationAccess()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        refreshLocationAccess()
        val connectivity = getSystemService(ConnectivityManager::class.java)?.internetStatus()
            ?: flowOf(InternetStatus.UNAVAILABLE)
        setContent {
            val internet by connectivity.collectAsStateWithLifecycle(InternetStatus.CHECKING)
            BlindCurveApp(
                internet = internet,
                locationAccess = locationAccess,
                requestLocation = {
                    requestLocation.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                        )
                    )
                },
                openPermissionSettings = {
                    val uri = Uri.fromParts("package", packageName, null)
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
                },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        refreshLocationAccess()
    }

    private fun refreshLocationAccess() {
        locationAccess = LocationAccess.fromGrants(
            fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED,
            coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED,
        )
    }
}
