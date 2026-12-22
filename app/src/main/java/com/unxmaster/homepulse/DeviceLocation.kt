package com.unxmaster.homepulse

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.annotation.RequiresPermission
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

fun Context.hasWeatherPermission() =
    ContextCompat.checkSelfPermission(this, ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

class DeviceLocation(private val context: Context, private val geocoder: Geocoder = Geocoder(context)) {
    private val manager = context.getSystemService(LocationManager::class.java)
    private val executor = ContextCompat.getMainExecutor(context)

    suspend fun coordinates(cacheOnly: Boolean): Coordinates? {
        if (!context.hasWeatherPermission() || !LocationManagerCompat.isLocationEnabled(manager)) return null
        return try {
            val providers = buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
                add(LocationManager.NETWORK_PROVIDER)
            }.filter(manager::isProviderEnabled)
            val provider = providers.firstOrNull() ?: return null
            val cached = providers.mapNotNull(manager::getLastKnownLocation).maxByOrNull { it.elapsedRealtimeNanos }
            val fix = if (cacheOnly || cached?.isRecent(5.minutes) == true) {
                cached
            } else {
                withTimeoutOrNull(15.seconds) { request(provider) } ?: cached
            }
            fix?.takeIf { it.isRecent(30.minutes) }?.let { Coordinates(it.latitude, it.longitude) }
        } catch (_: SecurityException) {
            // A one-time grant can expire between checking permission and asking for a fix.
            null
        } catch (_: IllegalArgumentException) {
            // The provider may disappear while switching location services.
            null
        }
    }

    private fun Location.isRecent(limit: kotlin.time.Duration) =
        SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos in 0..limit.inWholeNanoseconds

    suspend fun placeName(point: Coordinates): String? = withContext(Dispatchers.IO) {
        if (!context.hasWeatherPermission() || !Geocoder.isPresent()) return@withContext null
        val address = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val result = CompletableDeferred<Address?>()
                geocoder.getFromLocation(point.latitude, point.longitude, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: List<Address>) {
                        result.complete(addresses.firstOrNull())
                    }

                    override fun onError(errorMessage: String?) {
                        result.complete(null)
                    }
                })
                withTimeoutOrNull(5.seconds) { result.await() }
            } else {
                @Suppress("DEPRECATION")
                geocoder.getFromLocation(point.latitude, point.longitude, 1)?.firstOrNull()
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } ?: return@withContext null
        listOf(address.locality, address.subLocality, address.subAdminArea, address.adminArea)
            .firstOrNull { !it.isNullOrBlank() }?.trim()
    }

    @RequiresPermission(ACCESS_COARSE_LOCATION)
    private suspend fun request(provider: String): Location? = suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { signal.cancel() }
        LocationManagerCompat.getCurrentLocation(manager, provider, signal, executor) { continuation.resume(it) }
    }
}
