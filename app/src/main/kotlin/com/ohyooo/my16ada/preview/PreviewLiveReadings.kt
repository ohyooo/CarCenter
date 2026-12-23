package com.ohyooo.my16ada.preview

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.sdk.CatalogCaller
import com.ohyooo.my16ada.sdk.CatalogMeasurement
import com.ohyooo.my16ada.sdk.InterfaceCatalog
import com.ohyooo.my16ada.sdk.My16Ada
import com.ohyooo.my16ada.sdk.PermissionState
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.Subscription
import com.ohyooo.my16ada.sdk.SystemExecution
import com.ohyooo.my16ada.sdk.probe.ExecutionRouter
import com.ohyooo.my16ada.sdk.requiresSuTelemetry


internal class LiveReadingStore {
    private val latest = LinkedHashMap<String, Reading>()
    val rows: Map<String, Reading> get() = latest
    var revision: Long = 0L
        private set

    fun accept(batch: List<Reading>, rootSince: Long = 0L) {
        if (batch.isEmpty()) {
            clear()
            return
        }
        var changed = false
        for (row in batch) {

            if (!row.requiresSuTelemetry || row.requestStartedNanos >= rootSince) {

                if (latest.put(row.id, row) !== row) changed = true
            } else if (row.value == null && latest.remove(row.id) != null) changed = true
        }
        if (changed) revision++
    }

    fun clearRoot() {
        if (latest.values.removeAll { it.requiresSuTelemetry }) revision++
    }

    fun clear() {
        if (latest.isEmpty()) return
        latest.clear()
        revision++
    }
}


internal class PreviewLiveReadings(
    private val context: Context,
    private val onChanged: () -> Unit,
    private val onStatsChanged: () -> Unit,
    private val onRecordReadings: (List<Reading>) -> Unit = {},
    private val onRecordSession: (Boolean) -> Unit = {},
) {
    private val handler = Handler(Looper.getMainLooper())
    private val store = LiveReadingStore()
    private var published = ReadingUi()
    private var publishedStoreRevision = store.revision
    private var epoch = 0L
    fun uiSnapshot(): ReadingUi = published


    fun forEachCurrentReading(action: (Reading) -> Unit) {
        store.rows.values.forEach(action)
    }

    private var session: My16Ada? = null
    private var subscription: Subscription? = null
    private var permissions = emptyMap<String, PermissionState>()
    private var cameraConnectionsDirty = true
    private var publishedCameras = emptyMap<My16Ada.Camera, My16Ada.CameraConnection>()
    fun permission(name: String): PermissionState? = permissions[name]
    val active: Boolean get() = session?.isRunning == true

    val diagnosticCatalog: InterfaceCatalog? get() =
        session?.takeIf { it.isRunning && !it.locationAccessLost }?.catalog
    val activeCatalog: InterfaceCatalog? get() = session?.takeIf { it.isRunning }?.catalog
    val cameraCatalog: InterfaceCatalog? get() = activeCatalog
    val rootEnabled: Boolean get() = session?.suEnabled == true
    val rootStats = PreviewRootStats(context, onStatsChanged)
    private var rootSince = Long.MAX_VALUE

    fun applyRoot(enabled: Boolean) {
        val sdk = session ?: return
        if (sdk.suEnabled == enabled) return
        rootSince = if (enabled) SystemClock.elapsedRealtimeNanos() else Long.MAX_VALUE
        sdk.suEnabled = enabled
        if (!enabled) {
            rootStats.clear()
            store.clearRoot()
            publishSnapshot()
        } else if (sdk.isRunning) {
            refreshRootTelemetry()
        }
    }

    fun refreshRootTelemetry() {
        if (rootEnabled && diagnosticCatalog?.refreshTelemetry(CatalogCaller.SYSTEM_STATS) != true) {
            Toast.makeText(context, R.string.check_stats_rejected, Toast.LENGTH_SHORT).show()
        }
    }

    fun refreshPermissions() {
        val sdk = session ?: return
        permissions = try {
            sdk.catalog.permissions(CatalogCaller.PERMISSIONS_PANEL).associate { it.name to it.state }
        } catch (e: RuntimeException) {
            android.util.Log.w("PreviewLiveReadings", "Permission state unavailable", e)
            emptyMap()
        }
        if (epoch != published.epoch || permissions != published.permissions) {
            cameraConnectionsDirty = true
            publishSnapshot()
        }
    }

    fun start(rootAllowed: Boolean): Boolean {
        if (session != null) return active
        return try {
            SystemExecution.register(::ExecutionRouter)
            val sdk = My16Ada(context, showLocationDetails = false,
                cameraGuidePointIndices = intArrayOf(), audioTrackNumbers = intArrayOf(),

                showAudioDetails = false, enableAudio = false)
            session = sdk
            epoch++
            applyRoot(rootAllowed)
            refreshPermissions()

            subscription = sdk.catalog.observeChanges(CatalogCaller.DASHBOARD_OBSERVER, false) { rows ->
                if (session !== sdk) return@observeChanges
                if (rows.isEmpty() || !sdk.isRunning) {
                    retire(null)
                    onRecordReadings(emptyList())
                    onChanged()
                    return@observeChanges
                }
                store.accept(rows, rootSince)
                if (rows.any { it.id.startsWith("hu.camera.") || it.id.startsWith("hu.unit.31.") })
                    cameraConnectionsDirty = true
                onRecordReadings(rows)
                if (!scheduled && publishedStoreRevision != store.revision) {
                    scheduled = true
                    handler.postDelayed(redraw, REDRAW_MS)
                }
            }
            if (!sdk.catalog.startSession(CatalogCaller.CONNECT)) {
                stop(CatalogCaller.DISCONNECT)
                false
            } else {
                onRecordSession(sdk.isRunning)
                true
            }
        } catch (e: RuntimeException) {
            android.util.Log.w("PreviewLiveReadings", "SDK session start failed", e)
            stop(CatalogCaller.DISCONNECT)
            false
        }
    }

    private fun publishSnapshot() {
        if (publishedStoreRevision == store.revision && published.epoch == epoch && published.permissions == permissions) return

        published = ReadingUi(epoch, published.revision + 1L, store.rows, permissions)
        publishedStoreRevision = store.revision
    }

    private var scheduled = false
    private val redraw = Runnable {
        scheduled = false
        if (publishedStoreRevision != store.revision) {
            publishSnapshot()
            onChanged()
        }
    }

    fun measure(measurement: CatalogMeasurement): Boolean = try {
        session?.takeIf { it.isRunning }?.catalog?.readOnce(CatalogCaller.MANUAL_MEASUREMENT, measurement) == true
    } catch (e: RuntimeException) {
        android.util.Log.w("PreviewLiveReadings", "SDK read request failed", e)
        false
    }

    fun cameraConnections(): Map<My16Ada.Camera, My16Ada.CameraConnection> {
        if (cameraConnectionsDirty) {
            publishedCameras = cameraCatalog?.cameraConnections(CatalogCaller.MANUAL_CAMERA).orEmpty()
            cameraConnectionsDirty = false
        }
        return publishedCameras
    }

    fun stop(caller: CatalogCaller = CatalogCaller.DISCONNECT) = retire(caller)

    private fun retire(caller: CatalogCaller?) {
        val sdk = session
        session = null
        val oldSubscription = subscription
        subscription = null
        handler.removeCallbacks(redraw)
        scheduled = false
        rootStats.clear()
        rootSince = Long.MAX_VALUE
        sdk?.suEnabled = false
        if (sdk != null) epoch++
        store.clear()
        permissions = emptyMap()
        publishedCameras = emptyMap()
        cameraConnectionsDirty = true
        publishSnapshot()
        try {
            oldSubscription?.cancel()
        } catch (e: RuntimeException) {
            android.util.Log.w("PreviewLiveReadings", "SDK observer cancellation failed", e)
        } finally {
            try {
                if (sdk != null && caller != null) sdk.catalog.stopSession(caller)
            } catch (e: RuntimeException) {
                android.util.Log.w("PreviewLiveReadings", "SDK session stop failed", e)
            } finally {
                if (sdk != null) onRecordSession(false)
            }
        }
    }

    private companion object {
        const val REDRAW_MS = 250L
    }
}
