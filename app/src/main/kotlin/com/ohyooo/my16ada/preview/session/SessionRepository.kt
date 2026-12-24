package com.ohyooo.my16ada.preview.session

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.LiveReadingStore
import com.ohyooo.my16ada.preview.PreviewLogLevel
import com.ohyooo.my16ada.preview.PreviewSettings
import com.ohyooo.my16ada.preview.logs.PreviewLogs
import com.ohyooo.my16ada.preview.remainingBackgroundRetentionMillis
import com.ohyooo.my16ada.sdk.CatalogCaller
import com.ohyooo.my16ada.sdk.CatalogMeasurement
import com.ohyooo.my16ada.sdk.InterfaceCatalog
import com.ohyooo.my16ada.sdk.My16Ada
import com.ohyooo.my16ada.sdk.PermissionState
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.Subscription
import com.ohyooo.my16ada.sdk.SystemExecution
import com.ohyooo.my16ada.sdk.probe.ExecutionRouter
import java.util.Collections
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow


internal class SessionRepository private constructor(private val context: Context) {
    class Observer(
        val changed: () -> Unit,
        val statsChanged: () -> Unit,
        val recordReadings: (List<Reading>) -> Unit,
        val recordSession: (Boolean) -> Unit,
        val recordFailed: () -> Unit,
        val settingsChanged: (Boolean) -> Unit,
        val expired: () -> Unit,
    )

    private var observer: Observer? = null
    private var failedRecorder: Observer? = null
    private val handler = Handler(Looper.getMainLooper())
    val settings = PreviewSettings(context, ::settingsChanged)
    private var enteredBackgroundAt: Long? = null
    private var expiredWhileDetached = false
    private val expiry = Runnable { scheduleExpiry() }
    private val expiryAlarm = SessionExpiryAlarm(context)
    private val store = LiveReadingStore()
    private val frames = MutableStateFlow(SessionFrame())
    val state = frames.asStateFlow()
    private var publishedStoreRevision = store.revision
    private var epoch = 0L
    private var uiVisible = false
    private var idlePhase = ConnectionPhase.OFFLINE

    fun attach(next: Observer) {
        if (observer === next) return
        setUiVisible(false)
        notifyRecorder { it.recordSession(false) }
        rootStats.clear()
        settings.reloadIdle()
        observer = next
        updateRecorderFailure(null)
        notifyRecorder { it.recordSession(active && !backgroundExpired()) }
    }

    fun owns(owner: Observer): Boolean = observer === owner

    fun detach(owner: Observer, keepForRecreation: Boolean) {
        if (!owns(owner)) return
        observer = null
        updateRecorderFailure(null)
        setUiVisible(false)

        rootStats.clear()
        if (!keepForRecreation) {
            clearDeadline()
            stop(CatalogCaller.STOP_ACTIVITY)
        } else if (rootEnabled) applyRoot(false)
    }

    fun onResume(owner: Observer) {
        if (!owns(owner)) return
        clearDeadline()
        setUiVisible(true)
        if (active) applyRoot(settings.rootAllowedForNewSession)
    }

    fun onPause(owner: Observer) {
        if (!owns(owner)) return
        setUiVisible(false)
        cancelConnection()
    }

    fun onBackground(owner: Observer) {
        if (!owns(owner)) return
        if (enteredBackgroundAt == null) enteredBackgroundAt = SystemClock.elapsedRealtime()
        scheduleExpiry()
    }

    private fun remaining() = remainingBackgroundRetentionMillis(
        settings.retention, enteredBackgroundAt, SystemClock.elapsedRealtime(),
    )

    fun backgroundExpired(): Boolean = expiredWhileDetached || remaining() == 0L

    fun prepareFreshLaunch() {
        if (observer != null) return

        expireIfDue()
        if (expiredWhileDetached) clearDeadline()
    }

    fun clearDeadline() {
        expiredWhileDetached = false
        enteredBackgroundAt = null
        handler.removeCallbacks(expiry)
        expiryAlarm.cancel()
    }

    fun expireIfDue() {
        if (!backgroundExpired()) return
        clearDeadline()
        val attached = observer
        if (attached == null) {
            expiredWhileDetached = true
            stop(CatalogCaller.STOP_ACTIVITY)
            PreviewLogs.Session.get(context).seal()
        } else attached.expired()
    }

    private fun scheduleExpiry() {
        handler.removeCallbacks(expiry)
        val deadline = settings.retention?.delayMillis?.let { delay -> enteredBackgroundAt?.plus(delay) }
        if (deadline == null) {
            expiryAlarm.cancel()
            return
        }
        val delay = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        if (delay == 0L) {
            expireIfDue()
            return
        }

        handler.postDelayed(expiry, delay)
        expiryAlarm.schedule(deadline)
    }

    private fun settingsChanged(failed: Boolean) {
        if (!settings.saving && (!settings.rootAllowed || uiVisible)) applyRoot(settings.rootAllowed)
        observer?.settingsChanged?.invoke(failed)
        scheduleExpiry()
    }

    fun beginConnection(): Boolean {
        if (session != null || idlePhase == ConnectionPhase.CONNECTING) return false
        idlePhase = ConnectionPhase.CONNECTING
        publishSnapshot()
        return true
    }

    fun cancelConnection() {
        if (idlePhase == ConnectionPhase.CONNECTING) {
            idlePhase = ConnectionPhase.OFFLINE
            publishSnapshot()
        }
    }

    fun catchUp() = publishSnapshot()

    val recorderFailed: Boolean get() = failedRecorder != null && failedRecorder === observer

    private fun updateRecorderFailure(owner: Observer?) {
        failedRecorder = owner
        val current = frames.value
        if (current.recorderFailed != recorderFailed) {
            frames.value = current.copy(recorderFailed = recorderFailed)
        }
    }

    private fun notifyRecorder(notify: (Observer) -> Unit) {
        val owner = observer ?: return
        if (failedRecorder === owner) return
        try {
            notify(owner)
        } catch (e: RuntimeException) {
            updateRecorderFailure(owner)
            reportFailure("DRIVING_RECORD_CONSUMER_FAILED", e)
            try {
                owner.recordSession(false)
            } catch (stopError: RuntimeException) {
                reportFailure("DRIVING_RECORD_STOP_FAILED", stopError)
            }
            try {
                owner.recordFailed()
            } catch (noticeError: RuntimeException) {
                reportFailure("DRIVING_RECORD_NOTICE_FAILED", noticeError)
            }
        }
    }

    private fun reportFailure(event: String, error: RuntimeException) {
        android.util.Log.e("SessionRepository", event, error)
        try {

            PreviewLogs.Session.get(context).event(PreviewLogLevel.ERROR, "event=$event exception=${error.javaClass.simpleName}")
        } catch (logError: RuntimeException) {
            android.util.Log.e("SessionRepository", "Could not write session failure log", logError)
        }
    }

    private fun setUiVisible(visible: Boolean) {
        uiVisible = visible
        if (!visible) {
            handler.removeCallbacks(redraw)
            scheduled = false
        }
    }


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
    val rootStats = PreviewRootStats(context) { observer?.statsChanged?.invoke() }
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
        val next = try {
            sdk.catalog.permissions(CatalogCaller.PERMISSIONS_PANEL).associate { it.name to it.state }
        } catch (e: RuntimeException) {
            android.util.Log.w("SessionRepository", "Permission state unavailable", e)
            emptyMap()
        }
        if (next != permissions) permissions = if (next.isEmpty()) emptyMap() else Collections.unmodifiableMap(next)
        if (epoch != frames.value.readings.epoch || permissions !== frames.value.readings.permissions) {
            cameraConnectionsDirty = true
            publishSnapshot()
        }
    }

    fun start(rootAllowed: Boolean) {
        if (session != null) return
        updateRecorderFailure(null)
        try {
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

                if (enteredBackgroundAt != null && backgroundExpired()) {
                    expireIfDue()
                    return@observeChanges
                }
                if (rows.isEmpty() || !sdk.isRunning) {
                    retire(null, if (sdk.locationAccessLost) ConnectionPhase.LOCATION_ACCESS_LOST else ConnectionPhase.OFFLINE)
                    notifyRecorder { it.recordReadings(emptyList()) }
                    observer?.changed?.invoke()
                    return@observeChanges
                }
                try {
                    store.accept(rows, rootSince)
                    if (rows.any { it.id.startsWith("hu.camera.") || it.id.startsWith("hu.unit.31.") })
                        cameraConnectionsDirty = true
                    if (uiVisible && !scheduled && publishedStoreRevision != store.revision) {
                        scheduled = true
                        handler.postDelayed(redraw, REDRAW_MS)
                    }
                } catch (e: RuntimeException) {
                    failReadingSession(e)
                    return@observeChanges
                }

                notifyRecorder { it.recordReadings(rows) }
            }
            if (!sdk.catalog.startSession(CatalogCaller.CONNECT)) {
                retire(CatalogCaller.DISCONNECT, ConnectionPhase.FAILED)
            } else {
                idlePhase = ConnectionPhase.OFFLINE
                publishSnapshot()
                notifyRecorder { it.recordSession(sdk.isRunning) }
            }
        } catch (e: RuntimeException) {
            android.util.Log.w("SessionRepository", "SDK session start failed", e)
            retire(CatalogCaller.DISCONNECT, ConnectionPhase.FAILED)
        }
    }

    private fun publishSnapshot() {
        val previous = frames.value.readings
        val newRows = publishedStoreRevision != store.revision || previous.epoch != epoch
        val readings = if (!newRows && previous.permissions === permissions) previous else {
            val ids = store.takeChangedIds()
            val delta = if (previous.epoch == epoch && ids != null) ReadingDelta(previous.revision, ids) else null
            publishedStoreRevision = store.revision
            ReadingUi(epoch, previous.revision + 1L, if (newRows) store.snapshotRows(previous.rows, ids) else previous.rows,
                permissions, delta, store.fmSourceSinceElapsedMillis)
        }
        val phase = if (active) store.activePhase else idlePhase
        if (readings !== previous || phase != frames.value.connection.phase)
            frames.value = SessionFrame(ConnectionUi(phase), readings, recorderFailed)
    }

    private var scheduled = false
    private val redraw = Runnable {
        scheduled = false
        if (uiVisible && publishedStoreRevision != store.revision) {
            try {
                publishSnapshot()
            } catch (e: RuntimeException) {
                failReadingSession(e)
                return@Runnable
            }
            observer?.changed?.invoke()
        }
    }

    fun measure(measurement: CatalogMeasurement): Boolean = try {
        session?.takeIf { it.isRunning }?.catalog?.readOnce(CatalogCaller.MANUAL_MEASUREMENT, measurement) == true
    } catch (e: RuntimeException) {
        android.util.Log.w("SessionRepository", "SDK read request failed", e)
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

    private fun failReadingSession(error: RuntimeException) {
        reportFailure("SDK_READING_STATE_FAILED", error)
        retire(CatalogCaller.DISCONNECT, ConnectionPhase.FAILED)
        observer?.changed?.invoke()
    }

    private fun retire(caller: CatalogCaller?, phase: ConnectionPhase = ConnectionPhase.OFFLINE) {
        idlePhase = phase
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
            android.util.Log.w("SessionRepository", "SDK observer cancellation failed", e)
        } finally {
            try {
                if (sdk != null && caller != null) sdk.catalog.stopSession(caller)
            } catch (e: RuntimeException) {
                android.util.Log.w("SessionRepository", "SDK session stop failed", e)
            } finally {
                if (sdk != null) notifyRecorder { it.recordSession(false) }
            }
        }
    }

    companion object {
        private const val REDRAW_MS = 250L
        @android.annotation.SuppressLint("StaticFieldLeak")
        private var shared: SessionRepository? = null
        fun deliverExpiry(token: String?) {
            val session = shared ?: return
            if (session.expiryAlarm.consume(token)) session.scheduleExpiry()
        }
        fun get(context: Context): SessionRepository {
            check(Looper.myLooper() == Looper.getMainLooper())
            return shared ?: SessionRepository(requireNotNull(context.applicationContext)).also { shared = it }
        }
    }
}
