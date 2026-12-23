package com.ohyooo.my16ada.sdk

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager


public data class LastLocationDetails(
    val state: DataState,
    val gpsAvailable: Boolean? = null,
    val sampleTimeMillis: Long? = null,
    val accuracyMeters: Float? = null,
    val bearingDegrees: Float? = null,
    val speedMetersPerSecond: Float? = null,
)

internal fun readAndroidLocationDetails(context: Context, stillCurrent: () -> Boolean): LastLocationDetails {
    fun allowed() = AppPermissions.check(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    return try {
        if (!stillCurrent()) return LastLocationDetails(DataState.UNAVAILABLE)
        if (!allowed()) return LastLocationDetails(DataState.DENIED)
        val service = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return LastLocationDetails(DataState.UNAVAILABLE)
        val provider = LocationManager.GPS_PROVIDER
        val available = provider in service.allProviders
        if (!stillCurrent()) return LastLocationDetails(DataState.UNAVAILABLE)
        if (!available) return LastLocationDetails(DataState.UNAVAILABLE, gpsAvailable = false)
        val fix = service.getLastKnownLocation(provider)
        if (!allowed()) return LastLocationDetails(DataState.DENIED)
        if (!stillCurrent()) return LastLocationDetails(DataState.UNAVAILABLE)
        if (fix == null) return LastLocationDetails(DataState.UNAVAILABLE, gpsAvailable = true)
        val time = fix.time.takeIf { it > 0L }
            ?: return LastLocationDetails(DataState.INVALID, gpsAvailable = true)
        LastLocationDetails(DataState.CACHED, gpsAvailable = true, sampleTimeMillis = time,
            accuracyMeters = fix.takeIf { it.hasAccuracy() }?.accuracy?.takeIf { it.isFinite() && it >= 0f },
            bearingDegrees = fix.takeIf { it.hasBearing() }?.bearing?.takeIf { it.isFinite() && it >= 0f && it < 360f },
            speedMetersPerSecond = fix.takeIf { it.hasSpeed() }?.speed?.takeIf { it.isFinite() && it >= 0f })
    } catch (_: SecurityException) {
        LastLocationDetails(DataState.DENIED)
    } catch (_: RuntimeException) {
        LastLocationDetails(DataState.ERROR)
    }
}
