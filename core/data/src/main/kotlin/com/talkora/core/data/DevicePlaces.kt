package com.talkora.core.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.DeviceLocation
import com.talkora.core.contracts.Place
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/** One fix from the phone's own location service: no map service and no key. */
internal class DevicePlaces(private val context: Context) : DeviceLocation {
    @SuppressLint("MissingPermission")
    override suspend fun current(): AppResult<Place> {
        val fine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return fail(AppError.PermissionMissing(Manifest.permission.ACCESS_FINE_LOCATION))
        val manager = context.getSystemService(LocationManager::class.java) ?: return fail(AppError.InvalidInput("locationOff"))
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER)
            .filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) return fail(AppError.InvalidInput("locationOff"))
        val recent = providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 2 * 60_000 }.minByOrNull { it.accuracy }
        val fix = recent ?: withTimeoutOrNull(15_000) { fresh(manager, providers.first()) }
            ?: providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
            ?: return fail(AppError.Offline)
        val address = withContext(Dispatchers.IO) { addressOf(fix) }
        return AppResult.Success(Place(fix.latitude, fix.longitude, fix.accuracy.toInt().takeIf { fix.hasAccuracy() }, address))
    }

    @SuppressLint("MissingPermission")
    private suspend fun fresh(manager: LocationManager, provider: String): Location? = suspendCancellableCoroutine { done ->
        if (Build.VERSION.SDK_INT >= 30) {
            val cancel = CancellationSignal()
            done.invokeOnCancellation { cancel.cancel() }
            manager.getCurrentLocation(provider, cancel, context.mainExecutor) { done.resume(it) }
        } else {
            val listener = object : android.location.LocationListener {
                override fun onLocationChanged(location: Location) {
                    manager.removeUpdates(this)
                    if (done.isActive) done.resume(location)
                }
                override fun onProviderDisabled(p: String) {}
                override fun onProviderEnabled(p: String) {}
                @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
                override fun onStatusChanged(p: String?, status: Int, extras: android.os.Bundle?) {}
            }
            done.invokeOnCancellation { runCatching { manager.removeUpdates(listener) } }
            @Suppress("DEPRECATION")
            manager.requestSingleUpdate(provider, listener, context.mainLooper)
        }
    }

    private fun addressOf(fix: Location): String? = runCatching {
        if (!Geocoder.isPresent()) return null
        @Suppress("DEPRECATION")
        Geocoder(context, Locale.getDefault()).getFromLocation(fix.latitude, fix.longitude, 1)?.firstOrNull()?.let { a ->
            listOfNotNull(a.featureName?.takeIf { it != a.thoroughfare && it.any(Char::isLetter) }, a.thoroughfare, a.subLocality, a.locality)
                .distinct().joinToString(", ").ifBlank { a.getAddressLine(0) }
        }
    }.getOrNull()?.take(200)
}
