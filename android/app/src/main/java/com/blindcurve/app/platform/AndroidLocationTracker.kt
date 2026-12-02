package com.blindcurve.app.platform

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.core.location.LocationCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import com.blindcurve.app.domain.GeoPoint
import com.blindcurve.app.domain.LocationAccess
import com.blindcurve.app.domain.LocationFix
import com.blindcurve.app.domain.LocationObservation
import com.blindcurve.app.domain.LocationTracker
import com.blindcurve.app.domain.ProviderStatus
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.LocationAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.retryWhen
import java.util.concurrent.atomic.AtomicBoolean

internal class AndroidLocationTracker(private val context: Context) : LocationTracker {
    private val manager = context.getSystemService(LocationManager::class.java)

    private sealed interface Source {
        data class Inactive(val status: ProviderStatus) : Source
        data class Platform(val provider: String) : Source
        data object Fused : Source
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observations(access: LocationAccess, intervalMillis: Long): Flow<LocationObservation> {
        val supportsFused = GoogleApiAvailability.getInstance()
            .isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        return flow {
            while (true) {
                emit(selectSource(access, supportsFused))
                delay(intervalMillis)
            }
        }.distinctUntilChanged().flatMapLatest { source ->
            when (source) {
                is Source.Inactive -> flowOf(LocationObservation.Status(source.status))
                is Source.Platform -> retrySource { platformUpdates(source.provider, intervalMillis, access) }
                Source.Fused -> retrySource { fusedUpdates(access, intervalMillis) }
            }
        }
    }

    private fun selectSource(access: LocationAccess, supportsFused: Boolean): Source {
        if (!hasAccess(access)) return Source.Inactive(ProviderStatus.PERMISSION_CHANGED)
        val locationManager = manager ?: return Source.Inactive(ProviderStatus.UNAVAILABLE)
        if (!LocationManagerCompat.isLocationEnabled(locationManager)) {
            return Source.Inactive(ProviderStatus.DISABLED)
        }
        if (supportsFused) return Source.Fused
        val candidates = if (access == LocationAccess.PRECISE) {
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        } else {
            listOf(LocationManager.NETWORK_PROVIDER)
        }
        return candidates.firstOrNull(locationManager::isProviderEnabled)?.let { Source.Platform(it) }
            ?: Source.Inactive(ProviderStatus.UNAVAILABLE)
    }

    private fun hasAccess(access: LocationAccess): Boolean {
        val current = LocationAccess.fromGrants(
            fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PERMISSION_GRANTED,
            coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PERMISSION_GRANTED,
        )
        return access.canTrack && current == access
    }

    private fun retrySource(updates: () -> Flow<LocationObservation>): Flow<LocationObservation> =
        updates().onStart {
            emit(LocationObservation.Status(ProviderStatus.STARTING))
        }.retryWhen { cause, _ ->
            if (cause !is ProviderRegistrationException) return@retryWhen false
            emit(LocationObservation.Status(ProviderStatus.UNAVAILABLE))
            delay(2_000)
            true
        }

    @SuppressLint("MissingPermission") // Foreground access is checked before registration and on delivery.
    private fun fusedUpdates(access: LocationAccess, intervalMillis: Long): Flow<LocationObservation> = callbackFlow {
        val client = LocationServices.getFusedLocationProviderClient(context)
        val priority = if (access == LocationAccess.PRECISE) Priority.PRIORITY_HIGH_ACCURACY
        else Priority.PRIORITY_BALANCED_POWER_ACCURACY
        val request = LocationRequest.Builder(priority, intervalMillis)
            .setMinUpdateIntervalMillis(intervalMillis)
            .setMaxUpdateAgeMillis(0)
            .setMaxUpdateDelayMillis(0)
            .setWaitForAccurateLocation(false)
            .build()
        val cancelled = AtomicBoolean(false)
        val callback = object : LocationCallback() {
            override fun onLocationAvailability(availability: LocationAvailability) {
                val status = if (availability.isLocationAvailable) ProviderStatus.READY
                else ProviderStatus.UNAVAILABLE
                trySend(LocationObservation.Status(status))
            }

            override fun onLocationResult(result: LocationResult) {
                if (!hasAccess(access)) {
                    trySend(LocationObservation.Status(ProviderStatus.PERMISSION_CHANGED))
                    return
                }
                val arrival = SystemClock.elapsedRealtimeNanos()
                result.locations.forEach { trySend(it.toObservation(arrival)) }
            }
        }
        try {
            client.requestLocationUpdates(request, callback, Looper.getMainLooper())
                .addOnSuccessListener {
                    // Cancellation can race an in-flight registration.
                    if (cancelled.get()) client.removeLocationUpdates(callback)
                }
                .addOnFailureListener { failure ->
                    if (failure is SecurityException) {
                        trySend(LocationObservation.Status(ProviderStatus.PERMISSION_CHANGED))
                        close()
                    } else {
                        close(ProviderRegistrationException(failure))
                    }
                }
        } catch (_: SecurityException) {
            trySend(LocationObservation.Status(ProviderStatus.PERMISSION_CHANGED))
            close()
        }

        awaitClose {
            cancelled.set(true)
            client.removeLocationUpdates(callback)
        }
    }

    @SuppressLint("MissingPermission") // Foreground access is checked before registration and on delivery.
    private fun platformUpdates(
        provider: String, intervalMillis: Long, access: LocationAccess,
    ): Flow<LocationObservation> = callbackFlow {
        val locationManager = checkNotNull(manager)
        val listener = object : LocationListenerCompat {
            override fun onLocationChanged(location: Location) {
                if (hasAccess(access)) {
                    trySend(location.toObservation(SystemClock.elapsedRealtimeNanos()))
                } else {
                    trySend(LocationObservation.Status(ProviderStatus.PERMISSION_CHANGED))
                }
            }
        }
        try {
            locationManager.requestLocationUpdates(provider, intervalMillis, 0f, listener, Looper.getMainLooper())
            trySend(LocationObservation.Status(ProviderStatus.READY))
        } catch (_: SecurityException) {
            trySend(LocationObservation.Status(ProviderStatus.PERMISSION_CHANGED))
            close()
        } catch (error: IllegalArgumentException) {
            close(ProviderRegistrationException(error))
        }
        awaitClose { locationManager.removeUpdates(listener) }
    }

    private class ProviderRegistrationException(cause: Throwable) : RuntimeException(cause)
}

private fun Location.toObservation(receivedAtNanos: Long): LocationObservation.Fix {
    val speed = if (hasSpeed()) speed.takeIf { it.isFinite() && it >= 0 } else null
    val travelBearing = if (hasBearing()) bearing.takeIf { it.isFinite() && it >= 0 && it < 360 } else null
    val altitude = if (hasAltitude()) altitude.takeIf(Double::isFinite) else null
    return LocationObservation.Fix(
        LocationFix(
            position = GeoPoint(latitude, longitude),
            horizontalAccuracyMeters = if (hasAccuracy()) accuracy.validAccuracy() else null,
            acquiredElapsedRealtimeNanos = elapsedRealtimeNanos,
            acquiredAtEpochMillis = time.takeIf { it > 0 },
            altitudeMeters = altitude,
            verticalAccuracyMeters = if (altitude != null && hasVerticalAccuracy()) {
                verticalAccuracyMeters.validAccuracy()
            } else null,
            speedMetersPerSecond = speed,
            speedAccuracyMetersPerSecond = if (speed != null && hasSpeedAccuracy()) {
                speedAccuracyMetersPerSecond.validAccuracy()
            } else null,
            bearingDegrees = travelBearing,
            bearingAccuracyDegrees = if (travelBearing != null && hasBearingAccuracy()) {
                bearingAccuracyDegrees.validAccuracy()
            } else null,
            isMock = LocationCompat.isMock(this),
        ),
        receivedAtNanos,
    )
}

private fun Float.validAccuracy(): Float? = takeIf { it.isFinite() && it >= 0 }
