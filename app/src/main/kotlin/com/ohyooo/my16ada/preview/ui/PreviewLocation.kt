package com.ohyooo.my16ada.preview.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import android.view.View
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.ScreenLocationDetailsBinding
import com.ohyooo.my16ada.preview.settingsBinding
import com.ohyooo.my16ada.sdk.CatalogCaller
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.InterfaceCatalog
import com.ohyooo.my16ada.sdk.LastLocationDetails
import com.ohyooo.my16ada.sdk.PermissionState
import com.ohyooo.my16ada.sdk.Subscription
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date


internal class PreviewLocation(private val context: Context, private val changed: () -> Unit) {
    var optedIn = false
        private set
    var permission: PermissionState? = null
        private set
    private sealed interface ReadPhase {
        data object Idle : ReadPhase
        data object Loading : ReadPhase
        data class Finished(val sample: LastLocationDetails) : ReadPhase
    }

    private var phase: ReadPhase = ReadPhase.Idle
    private var generation = 0L
    private var request: Subscription? = null

    fun enable(value: Boolean, sessionActive: Boolean) {
        refreshPermission()
        optedIn = value && sessionActive && permission == PermissionState.GRANTED
        if (!optedIn) clearRead()
        changed()
    }

    fun refreshPermission() {
        permission = locationPermission(context)
        if (permission != PermissionState.GRANTED) reset()
    }

    fun updateVisibility(catalog: InterfaceCatalog?) {
        if (catalog == null || !optedIn || permission != PermissionState.GRANTED) {
            clearRead()
            return
        }
        if (phase !== ReadPhase.Idle) return
        val ticket = ++generation
        phase = ReadPhase.Loading
        val subscription = catalog.readLastLocationDetails(CatalogCaller.LOCATION_DETAILS) { result ->
            if (ticket != generation || phase !== ReadPhase.Loading) return@readLastLocationDetails
            request = null
            refreshPermission()
            if (ticket == generation && optedIn) phase = ReadPhase.Finished(result)
            changed()
        }
        if (ticket != generation || phase !== ReadPhase.Loading) {
            subscription?.cancel()
            return
        }
        request = subscription
        if (subscription == null) phase = ReadPhase.Finished(LastLocationDetails(DataState.UNAVAILABLE))
    }

    fun reset() {
        optedIn = false
        clearRead()
    }

    fun clearRead() {
        generation++
        val old = request
        request = null
        phase = ReadPhase.Idle
        old?.cancel()
    }

    fun render(root: View, sessionActive: Boolean) = with(root.settingsBinding(ScreenLocationDetailsBinding::bind)) {
        val value = (phase as? ReadPhase.Finished)?.sample?.takeIf { optedIn && sessionActive && permission == PermissionState.GRANTED }
        val status = when {
            permission == PermissionState.DENIED || value?.state == DataState.DENIED -> R.string.st_location_denied
            permission != PermissionState.GRANTED -> R.string.st_location_permission_needed
            !sessionActive || !optedIn -> R.string.st_location_session_off
            value == null -> R.string.st_location_waiting
            value.gpsAvailable == false -> R.string.st_location_gps_absent
            value.state == DataState.INVALID -> R.string.st_location_invalid_sample
            value.state == DataState.ERROR -> R.string.st_location_read_failed
            value.state == DataState.CACHED -> R.string.st_location_cached
            else -> R.string.st_location_no_sample
        }
        stLocationStatus.setText(status)
        val sampleTime = value?.sampleTimeMillis
        stLocationSamples.visibility = if (sampleTime != null) View.VISIBLE else View.GONE
        stLocationSource.setText(if (value?.gpsAvailable == true) R.string.st_location_android_gps else R.string.st_placeholder)
        stSampleTime.text = sampleTime?.let { DateFormat.getDateTimeInstance().format(Date(it)) }
            ?: context.getText(R.string.st_placeholder)
        val format = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
        stAccuracy.text = value?.accuracyMeters?.let { context.getString(R.string.st_location_meters, format.format(it)) }
            ?: context.getText(R.string.st_accuracy_value)
        stBearing.text = value?.bearingDegrees?.let { context.getString(R.string.st_location_degrees, format.format(it)) }
            ?: context.getText(R.string.st_bearing_value)
        stSpeed.text = value?.speedMetersPerSecond?.let { context.getString(R.string.st_location_kph, format.format(it.toDouble() * 3.6)) }
            ?: context.getText(R.string.st_speed_value)
    }
}

@Suppress("DEPRECATION")
private fun locationPermission(context: Context): PermissionState? = try {
    val name = Manifest.permission.ACCESS_FINE_LOCATION
    val pm = context.packageManager
    when {
        pm.checkPermission(name, context.packageName) == PackageManager.PERMISSION_GRANTED -> PermissionState.GRANTED
        pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions?.contains(name) != true ->
            PermissionState.UNDECLARED
        else -> PermissionState.DENIED
    }
} catch (e: PackageManager.NameNotFoundException) {
    Log.w("CarCenterSettings", "App permission state unavailable", e)
    null
} catch (e: RuntimeException) {
    Log.w("CarCenterSettings", "Platform permission state unavailable", e)
    null
}
