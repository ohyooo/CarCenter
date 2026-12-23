
package com.ohyooo.my16ada.sdk

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.TextureView
import android.view.SurfaceView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import com.ohyooo.my16ada.sdk.audio.AudioController
import com.ohyooo.my16ada.sdk.headunit.AndroidSection
import com.ohyooo.my16ada.sdk.headunit.CameraPreview
import com.ohyooo.my16ada.sdk.headunit.HeadUnitProvider
import com.ohyooo.my16ada.sdk.vehicle.VehicleProvider
import com.ohyooo.my16ada.sdk.telemetry.TelemetryProvider
import com.ohyooo.my16ada.sdk.database.DatabaseProvider
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.TreeSet

public enum class PermissionState { GRANTED, DENIED, UNDECLARED }
public data class PermissionStatus(val name: String, val state: PermissionState)


internal object AppPermissions {
    val names: List<String> = Collections.unmodifiableList(listOf(
        "android.permission.ACCESS_FINE_LOCATION", "android.permission.BLUETOOTH",
        "android.permission.ACCESS_WIFI_STATE", "android.permission.ACCESS_NETWORK_STATE", "android.permission.CAMERA",
        My16Ada.VEHICLE_RW,
        "com.mitsubishielectric.ada.permission.diag.ACCESS_DIAG_SERVICE",
        "com.mitsubishielectric.ada.permission.screenshot.ACCESS_SCREENSHOT_SERVICE"
    ))

    fun declared(app: Context, trace: ReadTrace? = ReadTraceBus.trace): Set<String> =
        ReadTraceBus.value("android.api.PackageManager.getPackageInfo",
            state = { DataState.CACHED },
            classify = {
                when (it) {
                    is PackageManager.NameNotFoundException -> DataState.UNAVAILABLE
                    is SecurityException -> DataState.DENIED
                    else -> DataState.ERROR
                }
            }, request = "package=self;flags=GET_PERMISSIONS",
            response = { "declared_count=${it.size}" }, observer = trace) {
            app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
                .requestedPermissions?.toSet() ?: emptySet()
        }

    fun check(app: Context, name: String, trace: ReadTrace? = ReadTraceBus.trace): Int =
        ReadTraceBus.value("android.api.PackageManager.checkPermission",
            state = { if (it == PackageManager.PERMISSION_GRANTED) DataState.OK else DataState.UNAVAILABLE },
            classify = { if (it is SecurityException) DataState.DENIED else DataState.ERROR },
            request = "package=self;permission=$name", response = { it.toString() }, observer = trace) {
            app.packageManager.checkPermission(name, app.packageName)
        }

    fun status(app: Context, name: String, declared: Set<String>, trace: ReadTrace? = ReadTraceBus.trace): PermissionStatus {
        val state = when {
            check(app, name, trace) == PackageManager.PERMISSION_GRANTED -> PermissionState.GRANTED
            name !in declared -> PermissionState.UNDECLARED
            else -> PermissionState.DENIED
        }
        return PermissionStatus(name, state)
    }
}


public interface Subscription {
    public fun cancel()
}



private class SessionEmitter(
    val denied: () -> Unit, private val send: (List<Reading>) -> Unit
) : (List<Reading>) -> Unit {
    override fun invoke(rows: List<Reading>) = send(rows)
}


internal fun ((List<Reading>) -> Unit).locationDenied() {
    if (this is SessionEmitter) denied()
}


public fun interface ReadingObserver {
    public fun onReadings(rows: List<Reading>)
}


public class My16Ada(
    context: Context,
    providers: List<DataProvider> = listOf(VehicleProvider(), HeadUnitProvider(), TelemetryProvider(), DatabaseProvider())
) {

    public constructor(
        context: Context, showLocationDetails: Boolean,
        cameraGuidePointIndices: IntArray = intArrayOf(),
        audioTrackNumbers: IntArray = intArrayOf(),
        showAudioDetails: Boolean = false
    ) : this(context, showLocationDetails, cameraGuidePointIndices, audioTrackNumbers, showAudioDetails, true)


    public constructor(context: Context, showLocationDetails: Boolean, cameraGuidePointIndices: IntArray,
        audioTrackNumbers: IntArray, showAudioDetails: Boolean, enableAudio: Boolean) :
        this(context, showLocationDetails, cameraGuidePointIndices, audioTrackNumbers, showAudioDetails, enableAudio, enableAudio)


    public constructor(context: Context, showLocationDetails: Boolean, cameraGuidePointIndices: IntArray,
        audioTrackNumbers: IntArray, showAudioDetails: Boolean, enableAudio: Boolean, enableAudioDatabase: Boolean) : this(context, listOf(
        VehicleProvider(showLocationDetails = showLocationDetails, enableAudio = enableAudio),
        HeadUnitProvider(showLocationDetails, enableAudio = enableAudio),
        TelemetryProvider(),
        DatabaseProvider(cameraGuidePointIndices = cameraGuidePointIndices,
            audioTrackNumbers = if (enableAudio && enableAudioDatabase) audioTrackNumbers else intArrayOf(),
            showLocationDetails = showLocationDetails, showAudioDetails = enableAudio && enableAudioDatabase && showAudioDetails,
            enableAudio = enableAudio && enableAudioDatabase)
    )) {
        this.enableAudio = enableAudio
    }

    private var enableAudio = true
    private val app = context.applicationContext ?: context
    private val handler = Handler(Looper.getMainLooper())
    private val registry = linkedMapOf<String, DataProvider>()
    private class Observer(val changesOnly: Boolean, var skipThrough: Long, val listener: ReadingObserver)
    private class Queued(var row: Reading, var sequence: Long)
    private val listeners = linkedMapOf<Subscription, Observer>()
    private var active = emptyList<DataProvider>()
    private val positions = HashMap<String, Int>()
    private val latest = ArrayList<Reading>()
    private var denied = 0
    private var capabilityChannels: TreeSet<String>? = null
    private var published: List<Reading>? = null
    private val queueLock = Any()
    private var pending = linkedMapOf<String, Queued>()
    private var sequence = 0L
    private var scheduled = false
    @Volatile private var session = 0L
    public var isRunning: Boolean = false
        private set


    @Volatile public var locationAccessLost: Boolean = false
        private set

    private var binderRouter: SystemExecutor? = null
    private val binderScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val binderPending = mutableSetOf<SystemRequest>()


    public var suEnabled: Boolean = false
        set(value) {
            requireMain()
            field = value
            binderRouter?.setRootEnabled(value)
            registry.values.filterIsInstance<TelemetryProvider>().forEach { it.suEnabled = value }
        }

    private fun ensureBinderRouter(): SystemExecutor? =
        binderRouter ?: SystemExecution.create(app)?.also {
            it.setRootEnabled(suEnabled)
            binderRouter = it
        }

    public val catalog: InterfaceCatalog by lazy { InterfaceCatalog(this) }

    private var audioHandle: WeakReference<AudioController>? = null
    private var liveAudio: AudioController? = null
    public val audio: AudioController
        get() {
            requireMain()
            check(enableAudio) { "Audio is disabled for this session" }
            liveAudio?.let { return it }
            val controller = audioHandle?.get() ?: AudioController(app).also { audioHandle = WeakReference(it) }
            if (isRunning && !locationAccessLost) attachAudio(controller)
            return controller
        }

    private fun attachAudio(controller: AudioController) {
        controller.start(vendorProvider<HeadUnitProvider>(), vendorProvider<VehicleProvider>())
        liveAudio = controller
    }

    internal fun catalogAudioController(): AudioController? =
        if (enableAudio && isRunning && !locationAccessLost && FirmwareCompatibility.vendorSupported) audio else null

    internal fun existingCatalogAudioController(): AudioController? = liveAudio

    public val providerIds: List<String> get() = registry.keys.toList()

    init { providers.forEach { register(it) } }

    private fun requireMain() {
        check(Looper.myLooper() == Looper.getMainLooper()) { "Call on the main thread" }
    }

    public fun register(provider: DataProvider) {
        requireMain()
        check(!isRunning) { "Stop before changing providers" }
        require(provider.id.isNotBlank() && provider.id !in registry)
        if (provider is TelemetryProvider) provider.suEnabled = suEnabled
        registry[provider.id] = provider
    }

    public fun subscribe(listener: (List<Reading>) -> Unit): Subscription =
        catalog.observe(CatalogCaller.LEGACY_UNKNOWN, ReadingObserver(listener))


    public fun subscribeChanges(includeSnapshot: Boolean = true, listener: ReadingObserver): Subscription =
        catalog.observe(CatalogCaller.LEGACY_UNKNOWN, true, includeSnapshot, listener)

    internal fun observeCatalog(changesOnly: Boolean, includeSnapshot: Boolean, listener: ReadingObserver): Subscription {
        requireMain()
        val subscription = object : Subscription {
            override fun cancel() { requireMain(); listeners.remove(this) }
        }
        val skipThrough = if (includeSnapshot) 0L else synchronized(queueLock) { sequence }
        listeners[subscription] = Observer(changesOnly, skipThrough, listener)
        try { if (includeSnapshot) listener.onReadings(snapshot()) }
        catch (error: RuntimeException) {
            ReadTrace.failure(error)
            listeners.remove(subscription)
            throw error
        }
        return subscription
    }


    public val channelCount: Int
        get() { requireMain(); return if (locationAccessLost) 0 else latest.size }

    public val deniedChannelCount: Int
        get() { requireMain(); return if (locationAccessLost) 0 else denied }

    public fun snapshot(): List<Reading> {
        requireMain()
        if (locationAccessLost) return emptyList()
        return published ?: Collections.unmodifiableList(ArrayList(latest)).also { published = it }
    }


    public fun reading(id: String): Reading? {
        requireMain()
        return if (locationAccessLost) null else positions[id]?.let { latest[it] }
    }


    public fun readingsFor(entry: CatalogEntry): List<Reading> {
        requireMain()
        if (!isRunning || locationAccessLost || !entry.hasDirectReadings()) return emptyList()
        val fields = DirectFields(entry)
        return Collections.unmodifiableList(latest.filter { fields.contains(it.id) && it.isDirectValue() })
    }


    internal fun publicCapabilityReadings(entry: CatalogEntry): List<Reading> {
        requireMain()
        if (!isRunning || locationAccessLost) return emptyList()
        val keys = capabilityChannels ?: TreeSet(positions.keys).also { capabilityChannels = it }
        val fields = DirectFields(entry)
        val rows = linkedMapOf<String, Reading>()
        fun include(id: String) {
            val row = latest[positions[id] ?: return]
            if (fields.contains(id) && row.isDirectValue()) rows[id] = row
        }
        for (prefix in entry.readingPrefixes) {
            include(prefix)
            val descendants = "$prefix."
            for (id in keys.tailSet(descendants)) {
                if (!id.startsWith(descendants)) break
                include(id)
            }
        }
        return if (locationAccessLost) emptyList() else Collections.unmodifiableList(rows.values.toList())
    }

    private class DirectFields(entry: CatalogEntry) {
        private val matcher = ReadingMatcher(entry.readingPrefixes)
        private val filter = entry.channelFilter()
        fun contains(id: String) = matcher.matches(id) && filter?.invoke(id) != false
    }

    private fun Reading.isDirectValue() = !isReceiptOnly() && !fromCpuMask()


    public fun subscribeReadings(entry: CatalogEntry, listener: ReadingObserver): Subscription {
        requireMain()
        require(entry.hasDirectReadings()) { "A direct query or data callback is required" }
        return observeReadings(true, listener, DirectFields(entry)::contains)
    }


    public fun subscribeReadings(matcher: ReadingMatcher, listener: ReadingObserver): Subscription {
        requireMain()
        return observeReadings(false, listener, matcher::matches)
    }

    private fun observeReadings(
        direct: Boolean, listener: ReadingObserver, matches: (String) -> Boolean
    ): Subscription {
        val selected = linkedMapOf<String, Reading>()
        var initial = true
        return observeCatalog(changesOnly = true, includeSnapshot = true) { batch ->
            var changed = initial
            initial = false
            if (batch.isEmpty() || (direct && !isRunning) || locationAccessLost) {
                changed = changed || selected.isNotEmpty()
                selected.clear()
            } else {
                for (row in batch) {
                    if (!matches(row.id)) continue
                    if (!direct || row.isDirectValue()) {

                        selected[row.id] = row
                        changed = true
                    } else if (selected.remove(row.id) != null) changed = true
                }
            }
            if (changed) {
                if (locationAccessLost) selected.clear()
                listener.onReadings(Collections.unmodifiableList(selected.values.toList()))
            }
        }
    }


    public fun readingsFor(prefixes: Collection<String>): List<Reading> {
        requireMain()
        if (prefixes.isEmpty()) return emptyList()
        return readingsFor(ReadingMatcher(prefixes))
    }


    public fun readingsFor(matcher: ReadingMatcher): List<Reading> {
        requireMain()
        if (locationAccessLost) return emptyList()
        return Collections.unmodifiableList(latest.filter { matcher.matches(it.id) })
    }

    @Deprecated(
        "Use catalog.startSession(caller)",
        ReplaceWith("catalog.startSession(CatalogCaller.SDK_CLIENT)", "com.ohyooo.my16ada.sdk.CatalogCaller")
    )
    public fun start() { catalog.startSession(CatalogCaller.LEGACY_UNKNOWN) }

    internal fun startCatalogSession(): Boolean {
        requireMain()
        if (isRunning) return false
        locationAccessLost = false
        isRunning = true
        active = registry.values.toList()
        val token = session
        val send: (List<Reading>) -> Unit = { batch -> enqueue(token, batch) }
        val emitter = SessionEmitter({ denyLocation(token) }, send)
        active.forEach { provider ->
            if (session != token || locationAccessLost) return true
            guarded(provider.id, token) {
                val builtIn = provider is VehicleProvider || provider is HeadUnitProvider || provider is DatabaseProvider
                provider.start(app, if (builtIn) emitter else send)
            }
        }
        if (enableAudio && isRunning && token == session && !locationAccessLost) guarded("audio", token) {
            if (liveAudio == null) audioHandle?.get()?.let(::attachAudio)
        }
        return true
    }

    @Deprecated(
        "Use catalog.refreshSession(caller)",
        ReplaceWith("catalog.refreshSession(CatalogCaller.SDK_CLIENT)", "com.ohyooo.my16ada.sdk.CatalogCaller")
    )
    public fun refresh() { catalog.refreshSession(CatalogCaller.LEGACY_UNKNOWN) }

    internal fun refreshCatalogSession(): Boolean {
        requireMain()
        if (active.isEmpty() || locationAccessLost) return false
        val token = session
        var dispatched = false
        for (provider in active) {
            if (token != session || locationAccessLost) break
            dispatched = true
            guarded(provider.id, token) { provider.refresh() }
        }
        return dispatched
    }

    @Deprecated(
        "Use catalog.readTelemetryBefore(caller, deadline)",
        ReplaceWith("catalog.readTelemetryBefore(CatalogCaller.SDK_CLIENT, deadlineElapsedMillis)", "com.ohyooo.my16ada.sdk.CatalogCaller")
    )
    public fun refreshTelemetryBefore(deadlineElapsedMillis: Long): Subscription? =
        catalog.readTelemetryBefore(CatalogCaller.LEGACY_UNKNOWN, deadlineElapsedMillis)

    @Deprecated(
        "Use catalog.readTelemetryBefore(caller, deadline, trace)",
        ReplaceWith("catalog.readTelemetryBefore(CatalogCaller.SDK_CLIENT, deadlineElapsedMillis, trace)", "com.ohyooo.my16ada.sdk.CatalogCaller")
    )
    public fun refreshTelemetryBefore(deadlineElapsedMillis: Long, trace: ReadTrace): Subscription? =
        catalog.readTelemetryBefore(CatalogCaller.LEGACY_UNKNOWN, deadlineElapsedMillis, trace)

    internal fun requestTelemetryBefore(deadlineElapsedMillis: Long, trace: ReadTrace?): Subscription? {
        requireMain()
        val telemetry = if (isRunning && !locationAccessLost)
            active.firstOrNull { it is TelemetryProvider } as? TelemetryProvider else null
        if (telemetry == null) {
            trace?.report("linux.snapshot", ReadTracePhase.NOT_SENT, 0L)
            return null
        }
        return telemetry.refreshBefore(deadlineElapsedMillis, trace)
    }


    @Deprecated("Use the named refresh on catalog with an explicit caller")
    public fun refreshProvider(id: String): Boolean = catalog.refreshProvider(CatalogCaller.LEGACY_UNKNOWN, id)

    internal fun requestBinder(entry: CatalogEntry, request: SystemRequest): Boolean {
        requireMain()
        if (!isRunning || locationAccessLost || active.none { it.id == entry.provider }) return false
        val router = ensureBinderRouter() ?: return false
        if (!binderPending.add(request)) return true
        val token = session
        val channel = entry.readingPrefixes.single()
        router.setRootEnabled(suEnabled)
        binderScope.launch {
            try {
                val result = router.execute(request)
                if (token != session || !isRunning || locationAccessLost ||
                    (result.route == ExecutionRoute.ROOT_BINDER && !suEnabled)) return@launch
                val record = JSONObject(result.details)
                val state = when {
                    record.optString("valueState") == DataState.INVALID.name -> DataState.INVALID
                    result.status == AccessStatus.APP_GRANTED || result.status == AccessStatus.ROOT_GRANTED ->
                        when (record.optString("valueState")) {
                            DataState.OK.name -> DataState.OK
                            DataState.CACHED.name -> DataState.CACHED
                            else -> DataState.UNAVAILABLE
                        }
                    result.status == AccessStatus.UNSUPPORTED -> DataState.UNSUPPORTED
                    record.optString("exception") == SecurityException::class.java.name -> DataState.DENIED
                    else -> DataState.UNAVAILABLE
                }
                val value = if (state == DataState.OK || state == DataState.CACHED) record.getString("value") else null
                val detail = when {
                    value != null -> result.route.name
                    state == DataState.INVALID -> "返回值无效"
                    else -> record.optString("reason", result.status.name)
                }
                enqueue(token, listOf(Reading(channel, entry.name, entry.group, value,
                    state = state, source = entry.scope, detail = detail)))
            } finally {
                if (token == session) binderPending.remove(request)
            }
        }
        return true
    }

    internal fun refreshCatalogProvider(id: String): Boolean {
        requireMain()
        if (locationAccessLost) return false
        val provider = active.firstOrNull { it.id == id } ?: return false
        guarded(id, session) { provider.refresh() }
        return true
    }


    @Deprecated(
        "Use catalog.refreshAndroid(caller, sections)",
        ReplaceWith("catalog.refreshAndroid(CatalogCaller.SDK_CLIENT, *sections)", "com.ohyooo.my16ada.sdk.CatalogCaller")
    )
    public fun refreshSystem(vararg sections: AndroidSection): Boolean =
        catalog.refreshAndroid(CatalogCaller.LEGACY_UNKNOWN, *sections)

    internal fun refreshCatalogAndroid(sections: Set<AndroidSection>): Boolean {
        requireMain()
        if (!isRunning || locationAccessLost) return false
        val head = active.firstOrNull { it is HeadUnitProvider } as? HeadUnitProvider ?: return false
        return head.refreshSystem(sections)
    }


    public fun refreshSystemBefore(deadlineElapsedMillis: Long): Subscription? =
        refreshSystemBefore(deadlineElapsedMillis, *emptyArray<AndroidSection>())


    public fun refreshSystemBefore(deadlineElapsedMillis: Long, vararg sections: AndroidSection): Subscription? =
        catalog.readAndroidBefore(CatalogCaller.LEGACY_UNKNOWN, deadlineElapsedMillis, null, *sections)


    public fun refreshSystemBefore(deadlineElapsedMillis: Long, trace: ReadTrace, vararg sections: AndroidSection): Subscription? =
        catalog.readAndroidBefore(CatalogCaller.LEGACY_UNKNOWN, deadlineElapsedMillis, trace, *sections)

    internal fun requestSystemBefore(deadlineElapsedMillis: Long, sections: Array<out AndroidSection>,
        trace: ReadTrace?): Subscription? {
        requireMain()
        val head = if (isRunning && !locationAccessLost && deadlineElapsedMillis > SystemClock.elapsedRealtime())
            active.firstOrNull { it is HeadUnitProvider } as? HeadUnitProvider else null
        if (head == null) {
            trace?.report("hu.snapshot.state", ReadTracePhase.NOT_SENT, 0L)
            return null
        }
        return head.refreshSystemBefore(deadlineElapsedMillis, sections.toSet(), trace)
    }

    private inline fun <reified T : DataProvider> vendorProvider(): T? {
        requireMain()
        if (!isRunning || locationAccessLost || !FirmwareCompatibility.vendorSupported) return null
        return active.firstOrNull { it is T } as T?
    }

    internal fun readCatalogLocationDetails(trace: ReadTrace?, result: (LastLocationDetails) -> Unit): Subscription? {
        requireMain()
        val token = session
        if (!isRunning || locationAccessLost) return null
        val job = binderScope.launch {
            val sample = withContext(Dispatchers.IO) {
                val context = currentCoroutineContext()
                readAndroidLocationDetails(app) { context.isActive && token == session && !locationAccessLost }
            }
            if (!isRunning || token != session || locationAccessLost) return@launch

            trace?.report("catalog.location.last_cached", ReadTracePhase.OBSERVED, 0L, sample.state)
            result(sample)
        }
        return object : Subscription {
            override fun cancel() { requireMain(); job.cancel() }
        }
    }

    public enum class Camera(internal val device: Int, internal val id: Int, internal val source: Int) {
        FRONT(22, 1, 4), CORNER(23, 2, 5), MVC(21, 3, 6), REAR_WIDE(20, 0, 2), LANE_WATCH(8, 4, 1)
    }

    public enum class TurnSignal {
        OFF, RIGHT, LEFT, BOTH;

        internal companion object {
            fun decode(right: Int?, left: Int?): TurnSignal? = when {
                right == 0 && left == 0 -> OFF
                right == 1 && left == 0 -> RIGHT
                right == 0 && left == 1 -> LEFT
                right == 1 && left == 1 -> BOTH
                else -> null
            }
        }
    }

    @Volatile private var turnUntil = 0L

    private fun turnActive(): Boolean = SystemClock.elapsedRealtime() < turnUntil


    public fun readTurnSignal(result: (TurnSignal?) -> Unit) {
        requireMain()
        val token = session
        val requested = SystemClock.elapsedRealtime()
        val queued = vendorProvider<VehicleProvider>()?.readTurnSignal { signal ->
            result(signal.takeIf { token == session && isRunning && SystemClock.elapsedRealtime() - requested <= 500L })
        }
        if (queued != true) result(null)
    }


    public fun observeTurnSignal(result: (TurnSignal?) -> Unit): Subscription {
        requireMain()
        val since = SystemClock.elapsedRealtime()
        return observeCatalog(changesOnly = true, includeSnapshot = false) { batch ->
            var right: Reading? = null
            var left: Reading? = null
            var frame: Reading? = null
            var invalid = batch.isEmpty()
            for (row in batch) {
                when (row.id) {
                    "$TURN_FRAME.METER_TURN_SIGNAL_R_TURN" -> right = row
                    "$TURN_FRAME.METER_TURN_SIGNAL_L_TURN" -> left = row
                    "$TURN_FRAME.fcanCommonData.FcanId" -> frame = row
                    TURN_FRAME, "$TURN_FRAME.fcanCommonData" -> invalid = true
                    "vehicle.cpu.connection" -> if (row.state != DataState.OK && row.state != DataState.CACHED) invalid = true
                }
            }
            if (!invalid && right == null && left == null && frame == null) return@observeCatalog

            val receipt = frame?.callbackReceipt
            val now = SystemClock.elapsedRealtime()
            val signal = if (!invalid && receipt != null && receipt.receivedAtElapsedMillis >= since &&
                now - receipt.receivedAtElapsedMillis in 0L..500L && frame.value == "3224" &&
                frame.hasCallbackProof() && frame.state == DataState.OK &&
                right?.callbackReceipt === receipt && left?.callbackReceipt === receipt &&
                right.state == DataState.OK && left.state == DataState.OK
            ) TurnSignal.decode(right.value?.toIntOrNull(), left.value?.toIntOrNull()) else null
            turnUntil = when (signal) {
                TurnSignal.LEFT, TurnSignal.RIGHT -> checkNotNull(receipt).receivedAtElapsedMillis + TURN_HOLD_MS
                TurnSignal.OFF -> turnUntil
                TurnSignal.BOTH, null -> 0L
            }
            result(signal)
        }
    }


    public fun checkCameraPreview(camera: Camera, result: (Boolean) -> Unit): Unit =
        checkPreview(camera, false, result)

    public fun checkTurnPreview(result: (Boolean) -> Unit): Unit =
        checkPreview(Camera.REAR_WIDE, true, result)

    private fun checkPreview(camera: Camera, turn: Boolean, result: (Boolean) -> Unit) {
        val link = vendorProvider<HeadUnitProvider>()?.cameraLink() ?: return result(false)
        val token = session
        link.checkPreview(camera, turn) { allowed ->
            handler.post {
                result(allowed && token == session && isRunning && preview == null && (!turn || turnActive()))
            }
        }
    }

    public enum class RearView(internal val mode: Int) { WIDE(1), NORMAL(0), TOP_DOWN(2) }


    public fun requestRearView(owner: Subscription, view: RearView, onAccepted: (Boolean) -> Unit) {
        requireMain()
        val active = preview
        if (active == null || active !== owner || !isRunning) return onAccepted(false)
        active.requestRearView(view, onAccepted)
    }

    public enum class PreviewState { PLAYING, BUSY, DENIED, NO_SIGNAL, UNAVAILABLE, RELEASE_FAILED, NO_INPUT, BLACK_FRAMES, DISCONNECTED, VIDEO_BUSY }

    private var preview: CameraPreview? = null

    public enum class CameraConnection { CONNECTED, DISCONNECTED, UNKNOWN }

    public fun cameraConnection(camera: Camera): CameraConnection {
        if (vendorProvider<HeadUnitProvider>() == null) return CameraConnection.UNKNOWN
        fun value(id: String) = reading(id)?.takeIf { it.state == DataState.OK }?.value
        val unit = value("hu.unit.31.${camera.device}")
        val state = value("hu.camera.13.${camera.id}.cameraState")
        return when {
            state == "0" -> CameraConnection.CONNECTED
            state == "1" && unit == "1" -> CameraConnection.UNKNOWN
            state == "1" -> CameraConnection.DISCONNECTED
            unit == "1" -> CameraConnection.CONNECTED
            else -> CameraConnection.UNKNOWN
        }
    }

    public fun availableCameras(): List<Camera> =
        Camera.entries.filter { cameraConnection(it) == CameraConnection.CONNECTED }


    public fun previewCamera(camera: Camera, target: TextureView, onState: (PreviewState) -> Unit): Subscription? =
        previewCamera(camera, target, false, onState)


    public fun previewCamera(camera: Camera, target: TextureView, power: Boolean,
                             onState: (PreviewState) -> Unit
    ): Subscription? =
        startPreview(camera, target, power, onState)


    public fun previewCamera(
        camera: Camera, target: SurfaceView, power: Boolean,
        onReleased: () -> Unit = {}, onState: (PreviewState) -> Unit
    ): Subscription? =
        startPreview(camera, target, power, onState, onReleased)


    public fun previewTurnCamera(
        target: SurfaceView, onReleased: () -> Unit, onState: (PreviewState) -> Unit
    ): Subscription? = startPreview(Camera.REAR_WIDE, target, false, onState, onReleased, turn = true)

    private fun startPreview(
        camera: Camera, target: android.view.View, power: Boolean,
        onState: (PreviewState) -> Unit, onReleased: () -> Unit = {}, turn: Boolean = false
    ): Subscription? {
        if (power && camera != Camera.REAR_WIDE && camera != Camera.FRONT) return null
        requireMain()
        if (preview != null) return null
        val link = vendorProvider<HeadUnitProvider>()?.cameraLink() ?: return null
        val token = session
        if (turn && !turnActive()) return null
        val pulse = if (turn) ::turnActive else null
        val next = link.preview(camera, target, power, pulse) { owner, state ->
            if (preview === owner && state != PreviewState.PLAYING) preview = null
            if (state != null && token == session && isRunning) onState(state)
            if (state != PreviewState.PLAYING) onReleased()
        } ?: return null
        preview = next
        next.start()
        return next
    }

    public val canReadIgVoltage: Boolean
        get() = vendorProvider<VehicleProvider>()?.canReadIgVoltage == true

    @Deprecated(
        "Use catalog.readOnce(caller, CatalogMeasurement.IG_VOLTAGE)",
        ReplaceWith("catalog.readOnce(CatalogCaller.SDK_CLIENT, CatalogMeasurement.IG_VOLTAGE)", "com.ohyooo.my16ada.sdk.CatalogCaller", "com.ohyooo.my16ada.sdk.CatalogMeasurement")
    )
    public fun requestIgVoltageOnce(): Boolean =
        catalog.readOnce(CatalogCaller.LEGACY_UNKNOWN, CatalogMeasurement.IG_VOLTAGE)

    @Deprecated(
        "Use catalog.readOnce(caller, CatalogMeasurement.MAIN_BOARD_TEMPERATURE)",
        ReplaceWith("catalog.readOnce(CatalogCaller.SDK_CLIENT, CatalogMeasurement.MAIN_BOARD_TEMPERATURE)", "com.ohyooo.my16ada.sdk.CatalogCaller", "com.ohyooo.my16ada.sdk.CatalogMeasurement")
    )
    public fun requestMainBoardTemperature(): Boolean =
        catalog.readOnce(CatalogCaller.LEGACY_UNKNOWN, CatalogMeasurement.MAIN_BOARD_TEMPERATURE)

    internal fun requestCatalogMeasurement(measurement: CatalogMeasurement, trace: ReadTrace?): Boolean =
        when (measurement) {
            CatalogMeasurement.IG_VOLTAGE -> vendorProvider<VehicleProvider>()?.requestIgVoltageOnce(trace) == true
            CatalogMeasurement.MAIN_BOARD_TEMPERATURE ->
                vendorProvider<HeadUnitProvider>()?.requestMainBoardTemperature(trace) == true
        }

    @Deprecated(
        "Use catalog.stopSession(caller)",
        ReplaceWith("catalog.stopSession(CatalogCaller.SDK_CLIENT)", "com.ohyooo.my16ada.sdk.CatalogCaller")
    )
    public fun stop() { catalog.stopSession(CatalogCaller.LEGACY_UNKNOWN) }

    internal fun stopCatalogSession(): Boolean {
        requireMain()
        if (!isRunning) return false
        publish(includeFull = endSession())
        return true
    }

    @IgnorableReturnValue
    private fun endSession(): Boolean {
        binderScope.coroutineContext.cancelChildren()
        binderPending.clear()
        binderRouter?.setRootEnabled(false)
        preview?.cancel()
        preview = null
        turnUntil = 0L
        synchronized(queueLock) {
            session++
            pending = linkedMapOf()
            scheduled = false
            handler.removeCallbacks(deliver)
        }
        val previous = active
        active = emptyList()
        isRunning = false
        val controller = liveAudio
        liveAudio = null
        try { controller?.stop() }
        catch (e: Exception) {
            ReadTrace.failure(e)
            SdkWarning.AUDIO_STOP.report()
        }
        for (provider in previous) {
            try { provider.stop() }
            catch (e: Exception) {
                ReadTrace.failure(e)
                SdkWarning.PROVIDER_STOP.report()
            }
        }
        val changed = latest.isNotEmpty()
        latest.clear()
        positions.clear()
        denied = 0
        capabilityChannels = null
        published = null
        return changed
    }

    private inline fun guarded(id: String, token: Long, action: () -> Unit) {
        try { action() }
        catch (e: Exception) {
            ReadTrace.failure(e)
            enqueue(token, listOf(Reading(
                "sdk.$id", id, "连接", null,
                state = if (e is SecurityException) DataState.DENIED else DataState.ERROR,
                source = id, detail = e.javaClass.simpleName
            )))
        }
    }

    private fun denyLocation(token: Long) {
        synchronized(queueLock) {
            if (token != session || locationAccessLost) return

            locationAccessLost = true
            pending = linkedMapOf()
            scheduled = false
            handler.removeCallbacks(deliver)
        }

        handler.postAtFrontOfQueue {
            if (session != token || !locationAccessLost) return@postAtFrontOfQueue
            endSession()
            publish()
        }
    }

    private fun enqueue(token: Long, batch: List<Reading>) {

        if (token == session && !locationAccessLost) ReadTrace.listener?.let { sink ->
            for (row in batch) {
                if (row.state != DataState.ERROR && row.state != DataState.INVALID && row.state != DataState.DENIED) continue

                if (row.sensorReceipt != null || row.callbackReceipt != null) continue
                val channel = diagnosticPrefix.find(row.id)?.value ?: "provider"
                sink.reportDetails(channel, ReadTracePhase.OBSERVED, 0L, row.state,
                    request = "publish($channel)", response = row.state.name)
            }
        }
        synchronized(queueLock) {
            if (token != session || locationAccessLost || batch.isEmpty()) return
            val serial = ++sequence

            for (item in batch) {
                val queued = pending[item.id]
                if (queued == null) pending[item.id] = Queued(item, serial)
                else {
                    queued.row = item
                    queued.sequence = serial
                }
            }
            if (!scheduled) {
                scheduled = true
                handler.postDelayed(deliver, 100L)
            }
        }
    }

    private val deliver = Runnable {
        val batch = synchronized(queueLock) {
            if (locationAccessLost) return@Runnable


            val rows = pending.values
            pending = linkedMapOf()
            scheduled = false
            rows
        }
        for (entry in batch) {
            val row = entry.row
            val index = positions[row.id]
            if (index == null) {
                positions[row.id] = latest.size
                latest.add(row)
                capabilityChannels?.add(row.id)
            } else if (latest.set(index, row).state == DataState.DENIED) denied--
            if (row.state == DataState.DENIED) denied++
        }
        published = null
        publish(batch)
    }

    private fun publish(batch: Collection<Queued> = emptyList(), includeFull: Boolean = true) {
        val token = session
        var delta: List<Reading>? = null
        for (key in listeners.keys.toList()) {
            if (session != token || (locationAccessLost && batch.isNotEmpty())) break
            val observer = listeners[key] ?: continue
            val rows = when {
                !observer.changesOnly -> if (includeFull) snapshot() else continue
                batch.isEmpty() -> emptyList()
                observer.skipThrough != 0L -> {
                    val fresh = batch.mapNotNull { if (it.sequence > observer.skipThrough) it.row else null }
                    observer.skipThrough = 0
                    if (fresh.isEmpty()) continue
                    Collections.unmodifiableList(fresh)
                }
                else -> delta ?: Collections.unmodifiableList(batch.map { it.row }).also { delta = it }
            }
            if (locationAccessLost && rows.isNotEmpty()) break
            try { observer.listener.onReadings(rows) }
            catch (error: RuntimeException) {
                ReadTrace.failure(error)
                listeners.remove(key)
                SdkWarning.SUBSCRIBER_REMOVED.report()
            }
        }
    }


    @Deprecated(
        "Use catalog.permissions(caller)",
        ReplaceWith("catalog.permissions(CatalogCaller.SDK_CLIENT)", "com.ohyooo.my16ada.sdk.CatalogCaller")
    )
    public fun permissions(): List<PermissionStatus> = catalog.permissions(CatalogCaller.LEGACY_UNKNOWN)


    internal fun catalogSystemAccess(name: String): CapabilityAccess {
        requireMain()
        if (!isRunning || locationAccessLost || name !in AppPermissions.names) return CapabilityAccess.UNKNOWN
        return try {
            if (AppPermissions.check(app, name) == PackageManager.PERMISSION_GRANTED) CapabilityAccess.GRANTED
            else CapabilityAccess.DENIED
        } catch (error: SecurityException) {
            ReadTrace.failure(error)
            CapabilityAccess.UNKNOWN
        } catch (error: RuntimeException) {
            ReadTrace.failure(error)
            CapabilityAccess.UNKNOWN
        }
    }

    internal fun catalogPermissions(): List<PermissionStatus> {
        val declared = AppPermissions.declared(app)
        return AppPermissions.names.map { AppPermissions.status(app, it, declared) }
    }

    public companion object {
        private const val TURN_FRAME = "vehicle.cpu.229.callback.156"
        public const val TURN_HOLD_MS: Long = 1300L
        private val diagnosticPrefix = Regex("""^(?:hu|vehicle|database|linux|sdk)(?:\.[a-zA-Z_]{1,32})?(?:\.\d{1,3}\b)?""")
        public const val VEHICLE_RW: String = "com.mitsubishielectric.ada.permission.VEHICLE_RW"
    }
}
