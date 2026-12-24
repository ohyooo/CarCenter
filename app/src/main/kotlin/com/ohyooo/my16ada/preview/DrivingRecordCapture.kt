package com.ohyooo.my16ada.preview

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.driving.DrivingRecordParking
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.isReceiptOnly

internal const val MAX_RECORDED_FIXES = 2_400
private const val AUTO_SAVE_MS = 5 * 60_000L
private const val GPS_MIN_SPACING_MS = 2_000L
private const val GPS_MAX_CONTIGUOUS_GAP_MS = 15_000L
private const val GPS_MAX_ACCURACY_METERS = 100f
private const val NANOS_PER_MILLISECOND = 1_000_000L
private const val PREFS = "driving_records"
private const val STATS = "enabled"
private const val RETENTION = "retentionDays"
private const val SAVE_FAILED = "saveFailed"

private val RECORDED_GEAR_CHANNELS = setOf(
    DRIVE_GEAR_TYPE, DRIVE_GEAR, "vehicle.mitsubishi.100.callback.1", "vehicle.mitsubishi.100.subscription",
)

private fun Reading.automaticGearLabel(): String? = when (value) {
    "P (1)" -> "P"
    "R (2)" -> "R"
    "N (4)" -> "N"
    "D (8)" -> "D"
    else -> null
}


internal fun recordedGear(
    row: Reading, startElapsed: Long, lastElapsed: Long, automatic: Boolean = false,
): Pair<String, Long>? {
    if (row.state != DataState.OK || !row.hasCallbackProof() || row.observedAtMillis <= 0) return null
    val time = row.callbackReceipt?.receivedAtElapsedMillis ?: return null
    if (time <= startElapsed || time <= lastElapsed) return null
    val value = when {
        row.id == DRIVE_SHIFT && row.value == "R (1)" -> "R"
        automatic && row.id == DRIVE_GEAR -> row.automaticGearLabel() ?: return null
        else -> return null
    }
    return value to time
}


internal class DrivingRecordCapture(
    context: Context, private val store: DrivingRecordStore,
    private val onSaved: (Boolean) -> Unit, private val onChanged: () -> Unit,
) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val locations get() = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    private var visible = false
    private var connected = false
    private var draft: Draft? = null
    private val main = Handler(Looper.getMainLooper())
    private val parking = DrivingRecordParking(main, onChanged)
    private val gearReadings = mutableMapOf<String, Reading>()
    val parked: Boolean get() = parking.confirmed
    private var lastFixMillis: Long? = null
    private var sessionFixes = 0
    private val autoSave = object : Runnable {
        override fun run() {
            val current = draft ?: return
            val next = Draft(System.currentTimeMillis(), SystemClock.elapsedRealtime(), current.trip)
            next.confirmed = current.confirmed
            draft = next
            save(current, next.wall, next.elapsed)
            main.postDelayed(this, AUTO_SAVE_MS)
        }
    }
    private var lease: LocationListener? = null
    private var newSegment = true
    var gpsStatus = R.string.record_gps_need_session
        private set
    val gpsEnabled get() = lease != null
    val statsEnabled get() = prefs.getBoolean(STATS, false)
    val retentionDays get() = prefs.getInt(RETENTION, 0)
    val lastSaveFailed get() = prefs.getBoolean(SAVE_FAILED, false)
    val remainingFixes get() = MAX_RECORDED_FIXES - sessionFixes
    val canStartGps get() = draft?.let { hasActiveSession && it.confirmed && sessionFixes < MAX_RECORDED_FIXES } == true
    private val hasActiveSession get() = connected && visible && statsEnabled

    private class Draft(
        val wall: Long,
        val elapsed: Long,
        val trip: DrivingRecordStore.Trip = DrivingRecordStore.Trip(),
    ) {
        var count = 0
        var gear: String? = null
        var gearAt: Long? = null
        var lastGearElapsed = elapsed
        var confirmed = false
        val points = ArrayList<RecordedFix>()
    }

    fun permissionGranted(): Boolean =
        app.checkCallingOrSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun foreground(active: Boolean) {
        if (visible == active) return
        visible = active
        parking.foreground(active)
        if (active) beginIfReady() else finish()
    }

    fun session(active: Boolean) {
        if (connected == active) return
        connected = active
        gearReadings.clear()
        parking.session(active)
        if (active) beginIfReady() else finish()
    }

    fun setStats(enabled: Boolean) {
        prefs.edit().putBoolean(STATS, enabled).apply()
        if (enabled) beginIfReady() else finish()
        onChanged()
    }

    fun setRetention(days: Int) {
        prefs.edit().putInt(RETENTION, days).apply()
        onChanged()
    }

    fun observe(rows: List<Reading>) {
        if (!connected) return
        parking.observe(rows)
        var sourceLost = false
        var newAutomatic: Reading? = null
        var newSelector: Reading? = null
        for (row in rows) {
            val id = row.id
            if (id == "vehicle.mitsubishi.connection" && row.state != DataState.CACHED && row.state != DataState.OK) {
                sourceLost = true
                gearReadings.clear()
                break
            }
            if (id in RECORDED_GEAR_CHANNELS) gearReadings[id] = row
            if (id == DRIVE_GEAR) newAutomatic = row
            if (id == DRIVE_SHIFT && newSelector == null) newSelector = row
        }
        val current = draft ?: return
        if (gpsEnabled && !permissionGranted()) stopGps(R.string.record_gps_denied, clear = true)
        if (!current.confirmed && rows.any { row ->
                row.id.startsWith("vehicle.") && !row.isReceiptOnly() && row.state == DataState.OK &&
                    !row.value.isNullOrBlank() && row.hasCallbackProof() &&
                    (row.callbackReceipt?.receivedAtElapsedMillis ?: 0L) > current.elapsed
            }) {
            current.confirmed = true
            if (!gpsEnabled) gpsStatus = R.string.record_gps_off
            onChanged()
        }
        if (sourceLost || (newAutomatic == null && newSelector == null)) return
        val automatic = gearReadings[DRIVE_GEAR_TYPE].reportsAutomaticGearType()
        val primary = if (automatic) driveGearReport(gearReadings)?.takeIf {
            it.id == DRIVE_GEAR && it.state == DataState.OK && it.hasCallbackProof() &&
                it.observedAtMillis > 0 && it.automaticGearLabel() != null
        } else null

        val gear = (if (primary != null) newAutomatic?.takeIf { it === primary } else newSelector) ?: return
        val value = recordedGear(gear, current.elapsed, current.lastGearElapsed, automatic) ?: return
        current.gear = value.first
        current.lastGearElapsed = value.second
        current.gearAt = gear.observedAtMillis
        if (current.count < Int.MAX_VALUE) current.count++
    }

    fun startGps() {
        if (!canStartGps || gpsEnabled) return
        if (!permissionGranted()) {
            stopGps(R.string.record_gps_denied, clear = true)
            return
        }
        val manager = locations ?: run {
            stopGps(R.string.record_gps_unavailable)
            return
        }
        val generation = SystemClock.elapsedRealtimeNanos()
        newSegment = true
        val observer = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (lease !== this) return
                if (!permissionGranted()) {
                    stopGps(R.string.record_gps_denied, clear = true)
                    return
                }
                val current = draft ?: return
                if (!canStartGps || !accept(location, generation)) return
                val elapsed = location.elapsedRealtimeNanos / NANOS_PER_MILLISECOND
                if (lastFixMillis?.let { elapsed - it < GPS_MIN_SPACING_MS } == true) return
                val offset = elapsed - current.elapsed
                val previous = lastFixMillis
                val point = RecordedFix(location.latitude, location.longitude, location.time, offset,
                    newSegment || previous == null || elapsed - previous > GPS_MAX_CONTIGUOUS_GAP_MS)
                if (!point.valid()) return
                lastFixMillis = elapsed
                current.points.add(point)
                newSegment = false
                if (++sessionFixes >= MAX_RECORDED_FIXES) stopGps(R.string.record_gps_limit)
                else {
                    gpsStatus = R.string.record_gps_receiving
                    onChanged()
                }
            }

            override fun onProviderEnabled(provider: String) { newSegment = true }

            override fun onProviderDisabled(provider: String) {
                if (lease === this) stopGps(R.string.record_gps_unavailable)
            }

            @Deprecated("Present for the API 17 listener contract")
            override fun onStatusChanged(provider: String, status: Int, extras: Bundle?) = Unit
        }
        try {
            if (!manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                stopGps(R.string.record_gps_unavailable)
                return
            }
            lease = observer
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, GPS_MIN_SPACING_MS, 0f, observer, Looper.getMainLooper())
            gpsStatus = R.string.record_gps_active
            onChanged()
        } catch (_: SecurityException) {
            stopGps(R.string.record_gps_denied, clear = true)
        } catch (_: RuntimeException) {
            stopGps(R.string.record_gps_unavailable)
        }
    }

    fun stopGps(reason: Int = R.string.record_gps_off, clear: Boolean = false) {
        val observer = lease
        lease = null
        if (observer != null) {
            try { locations?.removeUpdates(observer) } catch (_: RuntimeException) {  }
        }
        if (clear) draft?.points?.clear()
        gpsStatus = reason
        newSegment = true
        onChanged()
    }

    private fun beginIfReady() {
        if (visible && connected && statsEnabled && draft == null) {
            lastFixMillis = null
            sessionFixes = 0
            draft = Draft(System.currentTimeMillis(), SystemClock.elapsedRealtime())
            main.postDelayed(autoSave, AUTO_SAVE_MS)
        }
        gpsStatus = when {
            !hasActiveSession -> R.string.record_gps_need_session
            draft?.confirmed != true -> R.string.record_gps_wait_vehicle
            gpsEnabled -> gpsStatus
            !canStartGps -> R.string.record_gps_limit
            else -> R.string.record_gps_off
        }
        onChanged()
    }

    private fun finish() {
        val endedAt = System.currentTimeMillis()
        val endedElapsed = SystemClock.elapsedRealtime()
        stopGps(R.string.record_gps_need_session, clear = !permissionGranted())
        val current = draft ?: return
        draft = null
        main.removeCallbacks(autoSave)
        save(current, endedAt, endedElapsed)
    }

    private fun save(current: Draft, endedAt: Long, endedElapsed: Long) {
        val fixes = current.points
        val record = DrivingRecord(0, current.wall, endedAt, (endedElapsed - current.elapsed).coerceAtLeast(0),
            current.count, current.gear, current.gearAt, fixes.size)
        store.save(current.trip, record, fixes, retentionDays, ::permissionGranted) { result ->
            if (result.isFailure || result.getOrNull() != null) {
                prefs.edit().putBoolean(SAVE_FAILED, result.isFailure).apply()
                onSaved(result.isSuccess)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun accept(location: Location, startNanos: Long): Boolean {
        if (location.provider != LocationManager.GPS_PROVIDER || location.elapsedRealtimeNanos <= startNanos ||
            location.elapsedRealtimeNanos > SystemClock.elapsedRealtimeNanos() ||
            !location.hasAccuracy() || !location.accuracy.isFinite() ||
            location.accuracy <= 0f || location.accuracy > GPS_MAX_ACCURACY_METERS) return false
        return if (Build.VERSION.SDK_INT >= 18) !location.isFromMockProvider
        else try {
            Settings.Secure.getInt(app.contentResolver, Settings.Secure.ALLOW_MOCK_LOCATION, 0) == 0
        } catch (_: RuntimeException) { false }
    }
}
