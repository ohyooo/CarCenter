
package com.ohyooo.my16ada.sdk.headunit

import android.Manifest
import android.app.ActivityManager
import android.app.UiModeManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.FeatureInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.location.Criteria
import android.location.LocationManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodecList
import android.media.audiofx.AudioEffect
import android.net.ConnectivityManager
import android.net.NetworkInfo
import android.net.TrafficStats
import android.net.wifi.SupplicantState
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.Environment
import android.os.PowerManager
import android.os.SystemClock
import android.os.Vibrator
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.Surface
import com.ohyooo.my16ada.sdk.AppPermissions
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.ReadTrace
import com.ohyooo.my16ada.sdk.ReadTracePhase
import com.ohyooo.my16ada.sdk.reportDetails
import com.ohyooo.my16ada.sdk.readTraceResponse
import com.ohyooo.my16ada.sdk.traceNumber
import com.ohyooo.my16ada.sdk.FirmwareCompatibility
import com.ohyooo.my16ada.sdk.PermissionState
import com.ohyooo.my16ada.sdk.Reading
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal fun Context.allows(permission: String) = checkCallingOrSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

private const val APP_PERMISSION_QUERY_SOURCE = "android.api.Context.checkCallingOrSelfPermission"

internal fun Reading.isUnconfirmedGpsPermission() =
    id == AndroidSection.GPS.stateId && state == DataState.ERROR && source == APP_PERMISSION_QUERY_SOURCE


internal const val STORED_MUSIC_LEVEL = "volume_music"
internal const val STORED_SCO_LEVEL = "volume_bluetooth_sco"


public enum class BluetoothAudioService(shortId: String, public val label: String) {
    SOURCE("110a", "A2DP 音源"), SINK("110b", "A2DP 接收端"),
    REMOTE_TARGET("110c", "AVRCP 被控端"), DISTRIBUTION("110d", "A2DP"),
    REMOTE_CONTROL("110e", "AVRCP"),
    HEADSET("1108", "HSP 耳机"), HEADSET_GATEWAY("1112", "HSP 音频网关"),
    HANDSFREE("111e", "HFP 免提端"), HANDSFREE_GATEWAY("111f", "HFP 音频网关");

    public val uuid: UUID = UUID.fromString("0000$shortId-0000-1000-8000-00805f9b34fb")

    public companion object {
        private val services = entries.associateBy { it.uuid }



        private val otherStandard = listOf("1105", "1124", "1115", "1116", "000f", "112f", "112e", "1133", "1132")
            .mapTo(HashSet()) { UUID.fromString("0000$it-0000-1000-8000-00805f9b34fb") }

        internal fun publicService(uuid: UUID) = uuid in services || uuid in otherStandard

        public fun fromUuid(uuid: UUID): BluetoothAudioService? = services[uuid]
    }
}


public enum class AndroidAudioEffectType(id: String, public val label: String) {
    ENVIRONMENTAL_REVERB("c2e5d5f0-94bd-4763-9cac-4e234d06839e", "环境混响"),
    PRESET_REVERB("47382d60-ddd8-11db-bf3a-0002a5d5c51b", "预设混响"),
    EQUALIZER("0bed4300-ddd6-11db-8f34-0002a5d5c51b", "均衡器"),
    BASS_BOOST("0634f220-ddd4-11db-a0fc-0002a5d5c51b", "低音增强"),
    VIRTUALIZER("37cc2c00-dddd-11db-8577-0002a5d5c51b", "虚拟环绕"),
    AUTOMATIC_GAIN_CONTROL("0a8abfe0-654c-11e0-ba26-0002a5d5c51b", "自动增益控制"),
    ACOUSTIC_ECHO_CANCELLER("7b491460-8d4d-11e0-bd61-0002a5d5c51b", "声学回声消除"),
    NOISE_SUPPRESSION("58b4b260-8e06-11e0-aa8e-0002a5d5c51b", "噪声抑制");

    public val uuid: UUID = UUID.fromString(id)

    public companion object {
        internal val placeholder: UUID = UUID.fromString("ec7178ec-e5e1-4432-a3f4-4657e6795210")
        private val types = entries.associateBy { it.uuid }


        public fun fromUuid(uuid: UUID): AndroidAudioEffectType? = types[uuid]
    }
}


internal data class PlugState(
    val hdmi: Boolean? = null, val analog: Boolean? = null, val digital: Boolean? = null,
    val usbConnected: Boolean? = null, val usbConfigured: Boolean? = null, val usbAudioSource: Boolean? = null,
    val headsetSeen: Boolean = false, val wiredMic: Boolean? = null,
    val dockSeen: Boolean = false, val dock: Int? = null,
    val a2dpPlaying: Boolean? = null, val headsetAudio: Int? = null,
    val adapterConnection: Int? = null,
    val storageLow: Boolean? = null, val storageFull: Boolean? = null
) {
    companion object {
        fun dockState(intent: Intent?): Int? {
            if (intent == null || intent.action != Intent.ACTION_DOCK_EVENT) return null
            return intent.getIntExtra(Intent.EXTRA_DOCK_STATE, -1).takeIf { it in 0..4 }
        }


        fun microphone(plug: Intent?): Boolean? {
            if (plug == null || plug.action != Intent.ACTION_HEADSET_PLUG || plug.getIntExtra("state", -1) != 1)
                return null
            return when (plug.getIntExtra("microphone", -1)) {
                0 -> false; 1 -> true; else -> null
            }
        }
    }
}


internal class SystemReadings(
    private val app: Context, private val location: AtomicBoolean?, private val locationDenied: AtomicBoolean,
    private val revealIdentifiers: Boolean = false,
    selection: Set<AndroidSection> = emptySet(),
    private val collectProcessMemory: Boolean = false,
    private val plugs: PlugState = PlugState(),
    private val usbModeOnly: Boolean = false,
    private val automatic: Boolean = false,
    private val bluetoothStatusOnly: Boolean = false,
    private val audioNoticeOnly: Boolean = false,
    private val wifiSignalFor: Int? = null,
    private val enableAudio: Boolean = true,
    private val trace: ReadTrace? = null,
    private val progress: ((AndroidSection, Collection<Reading>) -> Unit)? = null,
    private val current: () -> Boolean = { true }
) {
    private val showLocationDetails get() = location?.get() == true



    private val selection = if (enableAudio && AndroidSection.BLUETOOTH in selection)
        selection + AndroidSection.BLUETOOTH_PROFILES else selection



    private val result = linkedMapOf<AndroidSection, MutableMap<String, Reading>>()
    private lateinit var rows: MutableMap<String, Reading>
    private var prefix = ""
    private var group = ""
    private var source = ""


    private val nameNotice get() = if (revealIdentifiers) "" else "未显式允许显示名称，未调用名称读取接口"


    private fun NetworkInfo.known(): Boolean = localState()?.let { it != NetworkInfo.State.UNKNOWN } == true

    private fun NetworkInfo.localState(): NetworkInfo.State? = tracedCall(
        "android.local.NetworkInfo.getState",
        { if (it == null || it == NetworkInfo.State.UNKNOWN) DataState.UNAVAILABLE else DataState.CACHED },
        response = { it?.name ?: "null" }) { state }

    private fun NetworkInfo.localDetailedState(): NetworkInfo.DetailedState? =
        tracedCall(
            "android.local.NetworkInfo.getDetailedState", { if (it == null) DataState.UNAVAILABLE else DataState.CACHED },
            response = { it?.name ?: "null" }) { detailedState }

    private inline fun networkFlag(method: String, read: () -> Boolean): Boolean =
        tracedCall("android.local.NetworkInfo.$method", { DataState.CACHED }, response = { it.toString() }, read = read)

    private fun field(
        id: String, name: String, value: Any?, unit: String? = null, detail: String = "",
        state: DataState = DataState.OK, at: Long? = null
    ) {
        val v = if (prefix == AndroidSection.BUILD.key && value == Build.UNKNOWN) null
        else value?.toString()?.takeIf { it.isNotBlank() }
        val key = "hu.$prefix.$id"
        rows[key] = Reading(
            key, name, group, v, unit,
            if (v == null && (state == DataState.OK || state == DataState.CACHED)) DataState.UNAVAILABLE else state,
            source, detail = detail, sampledAtMillis = at, valueType = if (v == null) null else value?.javaClass?.simpleName
        )
    }



    private fun discardIncompleteInventory(section: AndroidSection) {
        when (section) {
            AndroidSection.BLUETOOTH, AndroidSection.BLUETOOTH_PROFILES -> rows.clear()
            AndroidSection.USB -> rows.keys.removeAll { !it.startsWith("hu.usb.mode.") }
            else -> Unit
        }
    }

    private inline fun <T> tracedCall(
        id: String, classify: (T) -> DataState, request: String = "()",
        noinline response: ((T) -> String?)? = null, securityFailure: DataState = DataState.DENIED, read: () -> T
    ): T {
        val observer = trace ?: return read()
        val started = SystemClock.elapsedRealtimeNanos()
        observer.reportDetails(id, ReadTracePhase.START, started, request = request)
        val value = try {
            read()
        } catch (e: PackageManager.NameNotFoundException) {
            ReadTrace.failure(e)
            observer.reportDetails(id, ReadTracePhase.FINISH, started, DataState.UNAVAILABLE, request = request)
            throw e
        } catch (e: RuntimeException) {
            ReadTrace.failure(e)
            observer.reportDetails(
                id, ReadTracePhase.FINISH, started,
                if (e is SecurityException) securityFailure else DataState.ERROR, request = request
            )
            throw e
        } catch (e: LinkageError) {
            ReadTrace.failure(e)
            observer.reportDetails(id, ReadTracePhase.FINISH, started, DataState.UNSUPPORTED, request = request)
            throw e
        }
        val result = if (id == "android.api.PowerManager.isScreenOn" && value == true)
            mapOf("result_screen_on" to 1L) else emptyMap()
        observer.reportDetails(
            id, ReadTracePhase.FINISH, started, classify(value), details = result,
            request = request, response = readTraceResponse(value, response)
        )
        return value
    }

    private fun permissionGranted(permission: String): Boolean =
        permissionResult(permission) == PackageManager.PERMISSION_GRANTED

    private fun permissionResult(permission: String, securityFailure: DataState = DataState.DENIED): Int = tracedCall(
        APP_PERMISSION_QUERY_SOURCE,
        {
            when (it) {
                PackageManager.PERMISSION_GRANTED -> DataState.OK
                PackageManager.PERMISSION_DENIED -> DataState.UNAVAILABLE
                else -> DataState.INVALID
            }
        }, request = "permission=$permission", response = { it.toString() }, securityFailure = securityFailure) {
        app.checkCallingOrSelfPermission(permission)
    }

    private fun enabledSettingState(value: Int): DataState = when (value) {
        0 -> DataState.UNAVAILABLE
        in 1..3 -> DataState.OK
        else -> DataState.INVALID
    }

    private inline fun <reified T : Any> resourceService(name: String): T? =
        tracedCall(
            "android.local.Context.getSystemService",
            { if (it == null) DataState.UNAVAILABLE else DataState.CACHED },
            request = "service=$name", response = { if (it == null) "null" else "wrapper=present" }) {
            app.getSystemService(name) as? T
        }

    private inline fun section(id: AndroidSection, title: String, api: String, permission: String? = null, read: () -> Unit) {


        if ((!enableAudio && id.isAudioSection) || (selection.isNotEmpty() && id !in selection) || !current()) return
        prefix = id.key
        group = title
        source = api
        rows = linkedMapOf()
        result[id] = rows
        val stateKey = id.stateKey
        val observer = trace
        val traceId = if (observer == null) "" else "android.section.${id.key}"
        var started: Long? = null
        var failure: DataState? = null
        var completed = false
        try {
            if (id == AndroidSection.GPS && location?.get() == false) {
                val denied = locationDenied.get()
                val state = if (denied) DataState.DENIED else DataState.ERROR
                failure = state
                field(stateKey, title, null, state = state,
                    detail = if (denied) permission ?: "系统拒绝访问" else "本次会话定位授权未确认")
                return
            }
            if (permission != null && !permissionGranted(permission)) throw SecurityException()
            if (observer != null) {
                val at = SystemClock.elapsedRealtimeNanos()
                started = at
                observer.reportDetails(traceId, ReadTracePhase.START, at, request = api)
            }
            read()
            if (rows.isEmpty()) field(stateKey, title, null, detail = "系统未提供该项")
            completed = true
        } catch (e: SecurityException) {
            ReadTrace.failure(e)
            failure = DataState.DENIED

            rows.clear()
            if (id == AndroidSection.BLUETOOTH_PROFILES)
                result[AndroidSection.BLUETOOTH]?.values?.removeAll { it.state != DataState.DENIED }
            field(stateKey, title, null, state = DataState.DENIED, detail = permission ?: "系统拒绝访问")
        } catch (e: RuntimeException) {
            ReadTrace.failure(e)
            failure = DataState.ERROR

            discardIncompleteInventory(id)
            field(
                if (rows.isEmpty()) stateKey else "error", title, null,
                state = DataState.ERROR, detail = e.javaClass.simpleName
            )
        } catch (e: LinkageError) {
            ReadTrace.failure(e)
            failure = DataState.UNSUPPORTED

            discardIncompleteInventory(id)
            field(
                if (rows.isEmpty()) stateKey else "error", title, null,
                state = DataState.UNSUPPORTED, detail = e.javaClass.simpleName
            )
        } finally {

            if (completed && (id == AndroidSection.BUILD || id == AndroidSection.RUNTIME ||
                    id == AndroidSection.RAM) && current()) {
                progress?.invoke(id, rows.values)
            }
            if (observer != null) {
                val at = started
                if (at == null) {
                    observer.reportDetails(
                        traceId, ReadTracePhase.NOT_SENT, 0L, failure, request = api,
                        response = permission?.let { "permission=$it state=$failure" })
                } else if (completed || failure != null) {
                    val counts = rows.values.groupingBy { it.state }.eachCount()
                    val details = if (failure == null) {
                        val fields = when (id) {
                            AndroidSection.SCREEN -> listOf("width", "height")
                            AndroidSection.RAM -> listOf("total", "avail")
                            else -> emptyList()
                        }
                        fields.mapNotNull { key -> rows["hu.${id.key}.$key"]?.traceNumber()?.let { "result_$key" to it } }.toMap()
                    } else emptyMap()
                    observer.reportDetails(
                        traceId, ReadTracePhase.FINISH, at, failure ?: counts.keys.singleOrNull(),
                        counts, details, request = api, response = if (details.isEmpty()) counts.toString() else details.toString()
                    )
                }
            }
        }
    }

    private fun deviceResources() {
        section(AndroidSection.BUILD, "系统", "android.os.Build") {
            field("model", "机型", Build.MODEL)
            field("brand", "品牌", Build.BRAND)
            field("manufacturer", "制造商", Build.MANUFACTURER)
            field("product", "产品", Build.PRODUCT)
            field("device", "设备代号", Build.DEVICE)
            field("board", "主板", Build.BOARD)
            field("hardware", "硬件平台", Build.HARDWARE)
            field("abi", "CPU ABI", Build.CPU_ABI)
            field("abi2", "次选 ABI", Build.CPU_ABI2)
            field("release", "Android 版本", Build.VERSION.RELEASE)
            field("api", "API 等级", Build.VERSION.SDK_INT)
            field("display", "构建版本", Build.DISPLAY)
            field("id", "构建 ID", Build.ID)
            field("incremental", "增量版本", Build.VERSION.INCREMENTAL)
            field("type", "构建类型", Build.TYPE)
            field("tags", "构建标签", Build.TAGS)
            field("fingerprint", "构建指纹", Build.FINGERPRINT)
            field("time", "系统构建时间", Build.TIME.takeIf { it > 0 }, "Unix ms")
            field("bootloader", "引导程序版本", Build.BOOTLOADER)
        }
        section(AndroidSection.RUNTIME, "系统", "SystemClock / System / Runtime / Process / Debug") {
            fun clock(api: String, read: () -> Long): Long = tracedCall(
                "android.local.$api",
                { DataState.OK }, response = { it.toString() }, read = read
            )
            field("elapsed", "开机时长", clock("SystemClock.elapsedRealtime") { SystemClock.elapsedRealtime() }, "ms", "含深度休眠")
            field("awake", "运行时长", clock("SystemClock.uptimeMillis") { SystemClock.uptimeMillis() }, "ms", "不含深度休眠")
            field("now", "系统时间", clock("System.currentTimeMillis") { System.currentTimeMillis() }, "Unix ms")
            val timeZone = tracedCall(
                "android.local.TimeZone.getDefault",
                { DataState.CACHED }, response = { "timezone=present;identifier=<omitted>" }) { TimeZone.getDefault() }
            field("tz", "时区", timeZone.id)
            val plainProperty = Regex("[A-Za-z0-9._+~-]+")
            fun systemProperty(key: String): String? = tracedCall(
                "android.local.System.getProperty",
                { if (it == null) DataState.UNAVAILABLE else DataState.CACHED }, request = "key=$key",
                response = { it?.let { raw -> if (plainProperty.matches(raw)) raw else "value=<omitted>" } ?: "null" }) {
                System.getProperty(key)
            }
            field("kernel", "内核版本", systemProperty("os.version"))
            field("arch", "系统架构", systemProperty("os.arch"))
            val runtime = Runtime.getRuntime()
            fun measured(api: String, sample: () -> Long): Long = tracedCall(
                "android.api.$api",
                { if (it >= 0L) DataState.OK else DataState.UNAVAILABLE }, response = { it.toString() }, read = sample
            )
            field(
                "cpu", "可用逻辑处理器", tracedCall(
                    "android.api.Runtime.availableProcessors",
                { if (it > 0) DataState.OK else DataState.INVALID }, response = { it.toString() }) { runtime.availableProcessors() })
            field("heap", "当前进程堆上限", measured("Runtime.maxMemory") { runtime.maxMemory() }, "B")
            field("heapTotal", "已分配进程堆", measured("Runtime.totalMemory") { runtime.totalMemory() }, "B")
            field("heapFree", "已分配堆中的空闲空间", measured("Runtime.freeMemory") { runtime.freeMemory() }, "B")
            field("cpuTime", "当前进程累计 CPU 时间", measured("Process.getElapsedCpuTime") { android.os.Process.getElapsedCpuTime() }, "ms")
            field("nativeHeap", "本地堆容量", measured("Debug.getNativeHeapSize") { Debug.getNativeHeapSize() }, "B")
            field("nativeUsed", "本地堆已分配", measured("Debug.getNativeHeapAllocatedSize") { Debug.getNativeHeapAllocatedSize() }, "B")
            field("nativeFree", "本地堆空闲", measured("Debug.getNativeHeapFreeSize") { Debug.getNativeHeapFreeSize() }, "B")
        }
        section(AndroidSection.SCREEN, "系统", "Resources.displayMetrics") {
            val m = tracedCall(
                "android.local.Resources.getDisplayMetrics",
                { if (it.widthPixels > 0 && it.heightPixels > 0) DataState.CACHED else DataState.UNAVAILABLE },
                response = { "widthPx=${it.widthPixels};heightPx=${it.heightPixels};densityDpi=${it.densityDpi}" }) {
                app.resources.displayMetrics
            }
            field("width", "应用可用宽度", m.widthPixels.takeIf { it > 0 }, "px", state = DataState.CACHED)
            field("height", "应用可用高度", m.heightPixels.takeIf { it > 0 }, "px", state = DataState.CACHED)
            field("density", "逻辑密度", m.densityDpi.takeIf { it > 0 }, "dpi", state = DataState.CACHED)
        }
        section(AndroidSection.DISPLAY, "显示", "DisplayManager.getDisplays / Display.getRealMetrics / getSize / getCurrentSizeRange") {
            val manager = resourceService<DisplayManager>(Context.DISPLAY_SERVICE) ?: return@section
            val sameFirmware = FirmwareCompatibility.vendorSupported


            fun confirmedInventory(items: Array<out Display>?) = !items.isNullOrEmpty() &&
                    (!sameFirmware || items.size != 1 || items[0].displayId != Display.DEFAULT_DISPLAY)

            val displays = tracedCall(
                "android.api.DisplayManager.getDisplays",
                { if (confirmedInventory(it)) DataState.OK else DataState.UNAVAILABLE },
                response = { it?.let { "count=${it.size}" } ?: "null" }) { manager.displays }
            val inventory = displays.takeIf { confirmedInventory(it) }
            val detail = if (sameFirmware && displays.size == 1 && inventory == null)
                "仅有主屏时无法区分真实清单与服务回退；独立屏幕读数另列" else ""
            field("count", "应用可见显示器数量", inventory?.size, detail = detail)
            field("ids", "显示器编号", inventory?.joinToString(",") { it.displayId.toString() }, detail = detail)
            val presentation = if (current() && displays.any { it.displayId != Display.DEFAULT_DISPLAY }) try {
                tracedCall(
                    "android.api.DisplayManager.getDisplays.presentation",
                    { if (it == null) DataState.UNAVAILABLE else DataState.OK },
                    request = "category=${DisplayManager.DISPLAY_CATEGORY_PRESENTATION}",
                    response = { it?.let { "count=${it.size}" } ?: "null" }) {
                    manager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                }?.mapTo(HashSet()) { it.displayId }
            } catch (caught: RuntimeException) {
                ReadTrace.failure(caught)
                null
            } else null
            val appSize = Point()
            val minimum = Point()
            val maximum = Point()
            for (screenIndex in displays.indices) {
                if (!current()) return@section
                val display = displays[screenIndex]
                val id = display.displayId
                val label = "显示器 #$id "
                val metrics = DisplayMetrics()
                val target = "display_index=$screenIndex"
                tracedCall(
                    "android.api.Display.getRealMetrics",
                    { if (metrics.widthPixels > 0 && metrics.heightPixels > 0) DataState.CACHED else DataState.UNAVAILABLE },
                    request = "$target;out=DisplayMetrics", response = {
                        "widthPx=${metrics.widthPixels};heightPx=${metrics.heightPixels};densityDpi=${metrics.densityDpi};xdpi=${metrics.xdpi};ydpi=${metrics.ydpi}"
                    }) { display.getRealMetrics(metrics) }
                tracedCall(
                    "android.api.Display.getSize",
                    { if (appSize.x > 0 && appSize.y > 0) DataState.CACHED else DataState.UNAVAILABLE },
                    request = "$target;out=Point", response = { "x=${appSize.x};y=${appSize.y}" }) { display.getSize(appSize) }
                tracedCall(
                    "android.api.Display.getCurrentSizeRange",
                    {
                        if (minimum.x > 0 && minimum.y > 0 && maximum.x >= minimum.x && maximum.y >= minimum.y)
                            DataState.CACHED else DataState.UNAVAILABLE
                    },
                    request = "$target;out=min,max", response = {
                        "minX=${minimum.x};minY=${minimum.y};maxX=${maximum.x};maxY=${maximum.y}"
                    }) { display.getCurrentSizeRange(minimum, maximum) }
                val hz = tracedCall(
                    "android.api.Display.getRefreshRate",
                    { if (it.isFinite() && it > 0f) DataState.CACHED else DataState.UNAVAILABLE },
                    request = target, response = { it.toString() }) { display.refreshRate }
                val rotation = when (tracedCall(
                    "android.api.Display.getRotation",
                    { if (it in Surface.ROTATION_0..Surface.ROTATION_270) DataState.CACHED else DataState.INVALID },
                    request = target, response = { it.toString() }) { display.rotation }) {
                    Surface.ROTATION_0 -> 0
                    Surface.ROTATION_90 -> 90
                    Surface.ROTATION_180 -> 180
                    Surface.ROTATION_270 -> 270
                    else -> null
                }
                val valid = tracedCall(
                    "android.api.Display.isValid",
                    { if (it) DataState.OK else DataState.UNAVAILABLE },
                    request = target, response = { it.toString() }) { display.isValid }
                val unconfirmed = !valid && FirmwareCompatibility.vendorSupported
                field(
                    "$id.valid", label + "有效", valid.takeUnless { unconfirmed },
                    detail = if (unconfirmed) "显示器移除或服务未返回信息，无法确认" else ""
                )
                if (!valid) continue
                field("$id.width", label + "完整宽度", metrics.widthPixels.takeIf { it > 0 }, "px")
                field("$id.height", label + "完整高度", metrics.heightPixels.takeIf { it > 0 }, "px")
                field("$id.appWidth", label + "应用可用宽度", appSize.x.takeIf { it > 0 }, "px", "Display.getSize，不是物理面板尺寸")
                field("$id.appHeight", label + "应用可用高度", appSize.y.takeIf { it > 0 }, "px", "Display.getSize，不是物理面板尺寸")
                field("$id.density", label + "逻辑密度", metrics.densityDpi.takeIf { it > 0 }, "dpi")
                field("$id.xdpi", label + "横向像素密度", metrics.xdpi.takeIf { it.isFinite() && it > 0f }, "dpi", "显示服务报告，非实测")
                field("$id.ydpi", label + "纵向像素密度", metrics.ydpi.takeIf { it.isFinite() && it > 0f }, "dpi", "显示服务报告，非实测")
                field("$id.refresh", label + "刷新率", hz.takeIf { it.isFinite() && it > 0f }, "Hz")
                field("$id.rotation", label + "相对自然方向的旋转角", rotation, "°")
                val widths = minimum.x.takeIf { it > 0 && it <= maximum.x }?.let { it..maximum.x }
                val heights = minimum.y.takeIf { it > 0 && it <= maximum.y }?.let { it..maximum.y }
                field("$id.appWidthRange", label + "应用宽度范围", widths, "px", "平台标称范围，非当前窗口宽度")
                field("$id.appHeightRange", label + "应用高度范围", heights, "px", "平台标称范围，非当前窗口高度")
                if (id != Display.DEFAULT_DISPLAY)
                    field(
                        "$id.presentation", label + "系统列为演示屏", presentation?.contains(id)?.takeIf { it },
                        detail = "仅报告演示屏列表的明确匹配；不创建窗口或切换输出"
                    )
            }
        }
        section(AndroidSection.RAM, "资源", "ActivityManager.getMemoryInfo / Debug.getMemoryInfo / ActivityManager.getMyMemoryState / Debug") {
            val am = resourceService<ActivityManager>(Context.ACTIVITY_SERVICE) ?: return@section
            val m = ActivityManager.MemoryInfo()
            tracedCall("android.api.ActivityManager.getMemoryInfo", {
                if (m.hasSample()) DataState.OK else DataState.UNAVAILABLE
            }, request = "out=MemoryInfo", response = {
                "totalB=${m.totalMem};availB=${m.availMem};thresholdB=${m.threshold};low=${m.lowMemory}"
            }) { am.getMemoryInfo(m) }
            val returned = m.hasSample()
            field("total", "内存总量", m.totalMem.takeIf { it > 0 }, "B")
            field("avail", "可用内存", m.availMem.takeIf { returned && it >= 0 && (m.totalMem <= 0 || it <= m.totalMem) }, "B", state = if (returned && (m.availMem < 0 || (m.totalMem > 0 && m.availMem > m.totalMem))) DataState.INVALID else DataState.OK)
            field("threshold", "低内存阈值", m.threshold.takeIf { it > 0 }, "B")
            field("low", "处于低内存状态", m.lowMemory.takeIf { returned })
            val memoryClass = tracedCall(
                "android.api.ActivityManager.getMemoryClass",
                { if (it > 0) DataState.CACHED else DataState.UNAVAILABLE }, response = { it.toString() }) { am.memoryClass }
            field("class", "标准应用堆等级", memoryClass.takeIf { it > 0 }, "MB")
            val largeClass = tracedCall(
                "android.api.ActivityManager.getLargeMemoryClass",
                { if (it > 0) DataState.CACHED else DataState.UNAVAILABLE }, response = { it.toString() }) { am.largeMemoryClass }
            field("largeClass", "大堆应用堆等级", largeClass.takeIf { it > 0 }, "MB", "平台上限，不表示当前进程已申请大堆")


            if (!collectProcessMemory || !current()) return@section
            processMemory()
        }
        section(AndroidSection.STORAGE, "资源", "Environment / File / DeviceStorageMonitorService broadcasts") {
            if (FirmwareCompatibility.vendorSupported) {
                field(
                    "low", "数据盘空间紧张通知", plugs.storageLow, state = DataState.CACHED,
                    detail = "系统最近的空间紧张或恢复通知；无通知时未知"
                )
                field(
                    "full", "数据盘空间已满通知", plugs.storageFull, state = DataState.CACHED,
                    detail = "最近是否触发系统已满阈值；不代表可用字节为零"
                )
            }
            if (automatic) return@section
            for ([tag, dir] in listOf(
                "数据" to Environment.getDataDirectory(), "系统" to Environment.getRootDirectory(),
                "缓存" to Environment.getDownloadCacheDirectory()
            )) {
                val key = dir.name
                fun space(method: String, read: () -> Long): Long? =
                    tracedCall(
                        "android.api.File.$method", { if (it > 0L) DataState.OK else DataState.UNAVAILABLE },
                        request = "volume=$tag", response = { it.toString() }, read = read
                    ).takeIf { it > 0L }

                val total = space("getTotalSpace") { dir.totalSpace }
                field("$key.total", tag + "分区容量", total, "B")
                field(
                    "$key.free", tag + "分区剩余", total?.let { space("getFreeSpace") { dir.freeSpace } }, "B",
                    "未分配空间；零值与读取失败无法区分"
                )
                field(
                    "$key.usable", tag + "分区可用", total?.let { space("getUsableSpace") { dir.usableSpace } }, "B",
                    "普通进程可用空间，不保证本应用可写；零值与读取失败无法区分"
                )
            }
            if (!current()) return@section
            source = "Environment.getExternalStorageState"
            val externalTraceAt = if (trace == null) 0L else SystemClock.elapsedRealtimeNanos()
            trace?.report("android.api.Environment.getExternalStorageState", ReadTracePhase.START, externalTraceAt)
            var failure: DataState? = null
            val raw = try {
                Environment.getExternalStorageState()
            } catch (e: RuntimeException) {
                ReadTrace.failure(e)
                failure = when (e) {
                    is SecurityException -> DataState.DENIED
                    is IllegalArgumentException, is NullPointerException -> DataState.UNAVAILABLE
                    else -> DataState.ERROR
                }
                null
            }
            val state = when (raw) {
                Environment.MEDIA_UNMOUNTED, Environment.MEDIA_CHECKING, Environment.MEDIA_NOFS,
                Environment.MEDIA_MOUNTED, Environment.MEDIA_MOUNTED_READ_ONLY, Environment.MEDIA_SHARED,
                Environment.MEDIA_BAD_REMOVAL, Environment.MEDIA_UNMOUNTABLE -> DataState.OK

                Environment.MEDIA_REMOVED, null -> failure ?: DataState.UNAVAILABLE
                else -> DataState.INVALID
            }
            trace?.reportDetails(
                "android.api.Environment.getExternalStorageState", ReadTracePhase.FINISH,
                externalTraceAt, state, request = "()", response = when {
                    failure != null -> null
                    raw == null -> "null"
                    state == DataState.INVALID -> "value=<omitted>"
                    else -> raw
                }
            )
            field(
                "external", "主外部存储状态", raw.takeIf { state == DataState.OK },
                state = state, detail = when {
                    raw == Environment.MEDIA_REMOVED -> "未插入和系统读取失败均可返回 removed，不能区分"
                    state == DataState.DENIED -> "系统拒绝读取主外部存储状态"
                    state == DataState.UNAVAILABLE -> "未取得存储服务、主卷或其状态"
                    state == DataState.ERROR -> "读取主外部存储状态失败"
                    state == DataState.INVALID -> "系统未返回可识别的主卷状态"
                    else -> "主共享卷；不显示卷名或路径"
                }
            )
            val primaryKnown = FirmwareCompatibility.vendorSupported && state == DataState.OK
            if (!current()) return@section
            source = "Environment.isExternalStorageEmulated"
            field(
                "emulated", "主外部存储为模拟卷", tracedCall(
                    "android.api.Environment.isExternalStorageEmulated",
                    { if (it || primaryKnown) DataState.CACHED else DataState.UNAVAILABLE }, response = { it.toString() }) {
                    Environment.isExternalStorageEmulated()
                }.takeIf { it || primaryKnown },
                state = DataState.CACHED, detail = "缓存主卷属性；未取得主卷时，否与框架回退无法区分"
            )
            if (!current()) return@section
            source = "Environment.isExternalStorageRemovable"
            field(
                "removable", "主外部存储可移除", tracedCall(
                    "android.api.Environment.isExternalStorageRemovable",
                    { if (it || primaryKnown) DataState.CACHED else DataState.UNAVAILABLE }, response = { it.toString() }) {
                    Environment.isExternalStorageRemovable()
                }.takeIf { it || primaryKnown },
                state = DataState.CACHED, detail = "缓存主卷属性，不代表已插卡或可安全移除"
            )
        }
        section(AndroidSection.POWER, "电源", "PowerManager.isScreenOn") {
            val target = FirmwareCompatibility.vendorSupported
            val on = resourceService<PowerManager>(Context.POWER_SERVICE)?.let { power ->
                tracedCall(
                    "android.api.PowerManager.isScreenOn",
                    { if (it) DataState.OK else DataState.UNAVAILABLE }, response = { reported ->
                        when {
                            !target -> reported.toString()
                            reported -> "true;source=display_request_or_service_not_ready"
                            else -> "false;source=display_off_request_or_ipc_failure"
                        }
                    }) { power.isScreenOn }
            }
            field(
                "screen", if (target) "Android 屏幕软件回报" else "Android 报告屏幕开启", on?.takeIf { it },
                detail = if (target) "是值来自非熄屏显示请求，或是电源服务未就绪的回退；否值与 IPC 失败不可区分。非面板或供电实测"
                else "否值与电源服务失败回退无法区分；不是面板实测"
            )
        }
        section(AndroidSection.BATTERY, "电源", "ACTION_BATTERY_CHANGED") {
            val b = tracedCall(
                "android.api.Context.registerReceiver.batterySticky",
                { if (it == null) DataState.UNAVAILABLE else DataState.CACHED },
                request = "receiver=null;action=${Intent.ACTION_BATTERY_CHANGED}",
                response = { if (it == null) "null" else "extras=present;contents=<omitted>" }) {
                app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.extras
            } ?: return@section

            fun extra(key: String) = tracedCall(
                "android.local.Bundle.get.battery",
                { if (it == null) DataState.UNAVAILABLE else DataState.CACHED }, request = "key=$key",
                response = {
                    when (it) {
                        null -> "null"
                        is Int -> it.toString()
                        is Boolean -> it.toString()
                        else -> "value=<omitted>"
                    }
                }) { b.get(key) }

            fun number(k: String) = extra(k) as? Int
            val exists = extra(BatteryManager.EXTRA_PRESENT) as? Boolean
            field("present", "Android 报告电池存在", exists, detail = "平台电源信息，不能推断车辆蓄电池", state = DataState.CACHED)
            field("plugged", "电源连接位图", number(BatteryManager.EXTRA_PLUGGED)?.takeIf { it in 0..7 }, detail = "1 AC，2 USB，4 无线", state = DataState.CACHED)
            if (exists != true) return@section
            val level = number(BatteryManager.EXTRA_LEVEL)
            val scale = number(BatteryManager.EXTRA_SCALE)
            field(
                "level", "平台电池电量", if (scale != null && scale > 0 && level != null && level in 0..scale)
                    level * 100.0 / scale else null, "%", state = DataState.CACHED
            )
            field(
                "status", "平台电池状态", number(BatteryManager.EXTRA_STATUS)?.takeIf { it in 2..5 },
                detail = "2 充电，3 放电，4 未充电，5 已满；未知状态不作有效读数", state = DataState.CACHED
            )
            field("health", "平台电池健康码", number(BatteryManager.EXTRA_HEALTH)?.takeIf { it in 2..7 }, state = DataState.CACHED)
            field("technology", "平台电池类型", extra(BatteryManager.EXTRA_TECHNOLOGY) as? String, state = DataState.CACHED)
            field("voltage", "平台电池电压", number(BatteryManager.EXTRA_VOLTAGE)?.takeIf { it > 0 }, "mV", state = DataState.CACHED)
            field("temp", "平台电池温度", number(BatteryManager.EXTRA_TEMPERATURE)?.div(10.0), "°C", "平台上报值，非主板或座舱温度", state = DataState.CACHED)
        }
    }


    private fun ActivityManager.MemoryInfo.hasSample(): Boolean =
        totalMem > 0 || availMem > 0 || threshold > 0

    private fun processMemory() {
        val process = Debug.MemoryInfo()
        tracedCall(
            "android.api.Debug.getMemoryInfo",
            { if (process.totalPss > 0) DataState.OK else DataState.UNAVAILABLE }, request = "out=MemoryInfo", response = {
                "dalvikPssKiB=${process.dalvikPss};nativePssKiB=${process.nativePss};otherPssKiB=${process.otherPss}"
            }) { Debug.getMemoryInfo(process) }
        val pss = process.totalPss.takeIf { it > 0 }
        field("process.pss", "本进程 PSS", pss, "kB", "共享页按比例分摊，和堆分配量不是同一个指标")
        field("process.dalvik", "本进程托管堆 PSS", process.dalvikPss.takeIf { pss != null && it >= 0 }, "kB")
        field("process.native", "本进程本地堆 PSS", process.nativePss.takeIf { pss != null && it >= 0 }, "kB")
        field("process.other", "本进程其余 PSS", process.otherPss.takeIf { pss != null && it >= 0 }, "kB")

        field("process.privateDirty", "本进程私有脏页", process.totalPrivateDirty.takeIf {
            pss != null && it >= 0 && process.dalvikPrivateDirty >= 0 && process.nativePrivateDirty >= 0 && process.otherPrivateDirty >= 0
        }, "kB")
        field("process.sharedDirty", "本进程共享脏页", process.totalSharedDirty.takeIf {
            pss != null && it >= 0 && process.dalvikSharedDirty >= 0 && process.nativeSharedDirty >= 0 && process.otherSharedDirty >= 0
        }, "kB")
        field("process.dalvikPrivateDirty", "本进程托管堆私有脏页", process.dalvikPrivateDirty.takeIf { pss != null && it >= 0 }, "kB")
        field("process.dalvikSharedDirty", "本进程托管堆共享脏页", process.dalvikSharedDirty.takeIf { pss != null && it >= 0 }, "kB")
        field("process.nativePrivateDirty", "本进程本地堆私有脏页", process.nativePrivateDirty.takeIf { pss != null && it >= 0 }, "kB")
        field("process.nativeSharedDirty", "本进程本地堆共享脏页", process.nativeSharedDirty.takeIf { pss != null && it >= 0 }, "kB")
        field("process.otherPrivateDirty", "本进程其余私有脏页", process.otherPrivateDirty.takeIf { pss != null && it >= 0 }, "kB")
        field("process.otherSharedDirty", "本进程其余共享脏页", process.otherSharedDirty.takeIf { pss != null && it >= 0 }, "kB")
        if (!current()) return


        val self = ActivityManager.RunningAppProcessInfo()
        val own = tracedCall(
            "android.api.ActivityManager.getMyMemoryState",
            { if (it) DataState.CACHED else DataState.UNAVAILABLE }, request = "out=self",
            response = {
                if (it)
                    "importance=${self.importance};lastTrimLevel=${self.lastTrimLevel};importanceReasonCode=${self.importanceReasonCode}"
                else "self_result_unconfirmed"
            }) {
            ActivityManager.getMyMemoryState(self)
            self.pid == android.os.Process.myPid() && self.uid == android.os.Process.myUid()
        }
        field(
            "process.importance", "本进程重要等级", self.importance.takeIf { own && it > 0 },
            detail = "系统对本进程的内存回收优先级，非 CPU 调度优先级"
        )
        field(
            "process.trim", "本进程最近内存回收等级", self.lastTrimLevel.takeIf { own && it >= 0 },
            state = DataState.CACHED, detail = "最近一次 trim 等级，0 不代表系统内存充足"
        )
        val reason = self.importanceReasonCode.takeIf { own }
        val reasonState = when (reason) {
            null, ActivityManager.RunningAppProcessInfo.REASON_UNKNOWN -> DataState.UNAVAILABLE
            ActivityManager.RunningAppProcessInfo.REASON_PROVIDER_IN_USE,
            ActivityManager.RunningAppProcessInfo.REASON_SERVICE_IN_USE -> DataState.CACHED

            else -> DataState.INVALID
        }
        field(
            "process.importanceReason", "本进程重要等级原因", reason.takeIf { reasonState == DataState.CACHED },
            state = reasonState, detail = "1 内容提供方被使用，2 服务被使用；仅系统报告的原因类别"
        )
        if (!current()) return
        fun debugCount(method: String, sample: () -> Int): Int = tracedCall(
            "android.local.Debug.$method",
            { if (it > 0) DataState.CACHED else DataState.UNAVAILABLE }, response = { it.toString() }, read = sample
        )
        field("process.loadedClasses", "本进程已加载类数", debugCount("getLoadedClassCount") { Debug.getLoadedClassCount() }.takeIf { it > 0 })
        val local = debugCount("getBinderLocalObjectCount") { Debug.getBinderLocalObjectCount() }
        val proxies = debugCount("getBinderProxyObjectCount") { Debug.getBinderProxyObjectCount() }
        val deathRefs = debugCount("getBinderDeathObjectCount") { Debug.getBinderDeathObjectCount() }
        val observed = local > 0 || proxies > 0 || deathRefs > 0
        field("process.binderLocal", "本进程 Binder 本地对象数", local.takeIf { observed && it >= 0 })
        field("process.binderProxy", "本进程 Binder 代理对象数", proxies.takeIf { observed && it >= 0 })
        field(
            "process.binderDeathRefs", "本进程 Binder 失联通知对象数", deathRefs.takeIf { observed && it >= 0 },
            detail = "本进程持有的失联通知对象，不是服务死亡次数"
        )
    }

    fun snapshot(): Map<AndroidSection, MutableMap<String, Reading>> {
        result.clear()
        deviceResources()
        var audioReady: Boolean? = null
        section(AndroidSection.AUDIO, "音频", "AudioManager / AudioTrack / ACTION_HEADSET_PLUG / AudioService plug broadcasts") {
            val a = if (audioNoticeOnly) null else {
                app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@section
            }
            if (FirmwareCompatibility.vendorSupported) {
                val plugNote = "系统最近一次音频接入通知，不代表实际路由、播放能力或当前音源"
                field("hdmiPlug", "HDMI 音频接入", plugs.hdmi, detail = plugNote, state = DataState.CACHED)
                field("analogDock", "模拟音频底座接入", plugs.analog, detail = plugNote, state = DataState.CACHED)
                field("digitalDock", "数字音频底座接入", plugs.digital, detail = plugNote, state = DataState.CACHED)
            }
            if (a == null) return@section
            fun stream(s: Int, n: String) {
                if (!current()) return

                val reportedMax = a.getStreamMaxVolume(s)
                val max = reportedMax.takeIf { it > 0 }
                val reported = if (max != null && current()) a.getStreamVolume(s) else null
                val invalid = reported != null && max != null && reported !in 0..max
                field(
                    "volume.$s", n + "音量", reported?.takeIf { it > 0 && !invalid },
                    detail = when {
                        invalid -> "音量不在本次报告的范围内"
                        reported == 0 -> "框架返回 0，实际零音量与服务失败无法区分"
                        else -> "按 stream=$s 查询；主音量模式下为统一值"
                    }, state = if (invalid) DataState.INVALID else DataState.OK
                )
                field(
                    "max.$s", n + "音量上限", max, detail = "主音量模式下各流返回统一上限",
                    state = if (reportedMax < 0) DataState.INVALID else DataState.OK
                )
            }
            stream(AudioManager.STREAM_VOICE_CALL, "通话")
            stream(AudioManager.STREAM_SYSTEM, "系统")
            stream(AudioManager.STREAM_RING, "铃声")
            stream(AudioManager.STREAM_MUSIC, "媒体")
            stream(AudioManager.STREAM_ALARM, "闹钟")
            stream(AudioManager.STREAM_NOTIFICATION, "通知")
            stream(AudioManager.STREAM_DTMF, "拨号音")
            if (!current()) return@section
            field("active", "音乐流活动", a.isMusicActive)


            val mode = a.mode.takeIf { it in AudioManager.MODE_NORMAL..AudioManager.MODE_IN_COMMUNICATION }
            val control = a.takeIf { mode != null }
            audioReady = control != null
            field("mode", "音频模式", mode, detail = "0 普通，1 铃声，2 通话，3 通信")
            val ringer = control?.ringerMode
            field(
                "ringer", "铃声模式", ringer?.takeIf { it == AudioManager.RINGER_MODE_SILENT || it == AudioManager.RINGER_MODE_VIBRATE },
                detail = "0 静音，1 振动；2 与框架的服务失败回退重合，不能确认正常模式",
                state = if (ringer != null && ringer !in AudioManager.RINGER_MODE_SILENT..AudioManager.RINGER_MODE_NORMAL)
                    DataState.INVALID else DataState.OK
            )
            field("speaker", "扬声器免提通信策略标志", control?.isSpeakerphoneOn?.takeIf { it }, detail = "不是实际输出路由；false 与服务失败回退无法区分")
            field("mic", "麦克风静音", a.isMicrophoneMute)
            field("sco", "蓝牙 SCO 通信策略标志", control?.isBluetoothScoOn?.takeIf { it }, detail = "不是实际输出路由或耳机链路通知；false 与服务失败回退无法区分")
            field("scoOffCall", "非通话时支持 SCO", a.isBluetoothScoAvailableOffCall)

            @Suppress("DEPRECATION")
            val wired = a.isWiredHeadsetOn
            field("wired", "有线耳机连接", wired)
            if (wired && current() && FirmwareCompatibility.vendorSupported) {

                var failure: DataState? = null

                val microphone = if (plugs.headsetSeen) plugs.wiredMic else try {
                    PlugState.microphone(app.registerReceiver(null, IntentFilter(Intent.ACTION_HEADSET_PLUG)))
                } catch (caught: SecurityException) {
                    ReadTrace.failure(caught)
                    failure = DataState.DENIED; null
                } catch (caught: RuntimeException) {
                    ReadTrace.failure(caught)
                    failure = DataState.ERROR; null
                }
                field(
                    "wiredMic", "有线耳机带麦克风", microphone, state = failure ?: DataState.CACHED,
                    detail = "已连接且插入缓存匹配时的附件类型，不代表正在录音或当前输入路由"
                )
            }
            field(
                "a2dp", "Android 报告 A2DP 设备连接", a.isBluetoothA2dpOn,
                detail = "系统音频设备连接标志，不代表当前路由、播放状态或车机音源"
            )
            field(
                "sampleRate", "主输出采样率",
                a.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.takeIf { it > 0 },
                "Hz", "系统报告的默认输出参数，不代表正在播放的音轨"
            )
            field(
                "framesPerBuffer", "主输出每缓冲区帧数",
                a.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()?.takeIf { it > 0 },
                "帧", "系统报告的默认输出参数"
            )


            val fallbackHz = 44_100
            val reportedRate = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC)
            val rate = reportedRate.takeIf { it > 0 && it != fallbackHz }
            field(
                "musicRate", "音乐流框架报告采样率", rate, "Hz",
                if (reportedRate == fallbackHz) "框架返回 44100 Hz，无法区分实际报告与平台回退"
                else "框架报告，不是播放音轨或硬件实测",
                state = if (reportedRate < 0) DataState.INVALID else DataState.OK
            )
            if (!current()) return@section
            val buffer = rate?.takeIf { it in 4_000..48_000 }?.let {
                AudioTrack.getMinBufferSize(it, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            }
            field(
                "pcmBuffer", "音乐流双声道 PCM16 最小缓冲估算", buffer?.takeIf { it > 0 }, "B",
                "按已确认非回退的音乐流报告估算，不代表实际播放缓冲或延迟",
                state = if (buffer != null && buffer <= 0) DataState.ERROR else DataState.OK
            )


            if (FirmwareCompatibility.vendorSupported) stream(6, "蓝牙 SCO（非 A2DP）")
        }
        section(AndroidSection.NETWORK, "网络", "ConnectivityManager", Manifest.permission.ACCESS_NETWORK_STATE) {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@section
            val info = tracedCall(
                "android.api.ConnectivityManager.getActiveNetworkInfo",
                { if (it == null) DataState.UNAVAILABLE else DataState.OK },
                response = { if (it == null) "null" else "type=${it.type} state=${it.state} available=${it.isAvailable} connected=${it.isConnected}" }) { cm.activeNetworkInfo }
            val n = info?.takeIf { it.known() }
            field(
                "available", "系统返回活动网络信息", info?.let { true },
                detail = "未返回信息时无法区分无连接和服务不可用"
            )
            field(
                "transportAvailable", "默认网络的框架可用标志",
                n?.let { networkFlag("isAvailable") { it.isAvailable } }, state = DataState.CACHED,
                detail = "复用本次活动网络对象；不同于已连接，也不证明本应用能访问网络"
            )
            field("type", "网络类型", info?.typeName)
            field("state", "连接状态", n?.localState())
            field("detail", "详细连接状态", n?.localDetailedState())
            field("connected", "活动网络已连接", n?.let { networkFlag("isConnected") { it.isConnected } })
            field("subtype", "网络子类型", info?.subtypeName)
            field("roaming", "漫游", n?.let { networkFlag("isRoaming") { it.isRoaming } })
            field("metered", "计费网络", n?.let {
                tracedCall(
                    "android.api.ConnectivityManager.isActiveNetworkMetered",
                    { if (it || !FirmwareCompatibility.vendorSupported) DataState.OK else DataState.UNAVAILABLE },
                    response = { it.toString() }) { cm.isActiveNetworkMetered }
                    .takeIf { reported -> reported || !FirmwareCompatibility.vendorSupported }
            }, detail = "查询时的默认网络计费策略，不代表实际资费；同版否值与服务回退无法区分")
            field(
                "preference", "系统偏好网络类型", tracedCall(
                    "android.api.ConnectivityManager.getNetworkPreference",
                { if (it >= 0) DataState.CACHED else DataState.UNAVAILABLE }, response = { it.toString() }) {
                cm.networkPreference
            }.takeIf { it >= 0 },
                detail = "0 移动，1 Wi-Fi，7 蓝牙，9 以太网；系统偏好不等同当前连接"
            )
        }
        section(AndroidSection.WIFI, "网络", "WifiManager / getConnectionInfo / getDhcpInfo", Manifest.permission.ACCESS_WIFI_STATE) {
            val w = (app.applicationContext ?: app).getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return@section
            val state = tracedCall("android.api.WifiManager.getWifiState", { state ->
                when (state) {
                    WifiManager.WIFI_STATE_DISABLING, WifiManager.WIFI_STATE_DISABLED,
                    WifiManager.WIFI_STATE_ENABLING, WifiManager.WIFI_STATE_ENABLED -> DataState.OK

                    WifiManager.WIFI_STATE_UNKNOWN -> DataState.UNAVAILABLE
                    else -> DataState.INVALID
                }
            }, response = { it.toString() }) { w.wifiState }
            if (!current()) return@section
            fun wifiEnabled() = tracedCall(
                "android.api.WifiManager.isWifiEnabled",
                { if (it == (state == WifiManager.WIFI_STATE_ENABLED)) DataState.OK else DataState.UNAVAILABLE },
                response = { it.toString() }) { w.isWifiEnabled }

            val active = if (wifiSignalFor != null) state == WifiManager.WIFI_STATE_ENABLED else when (state) {
                WifiManager.WIFI_STATE_ENABLED -> if (wifiEnabled()) true else null
                WifiManager.WIFI_STATE_DISABLED -> if (wifiEnabled()) null else false
                else -> null
            }
            if (!current()) return@section
            val info = if (active == true) tracedCall(
                "android.api.WifiManager.getConnectionInfo",
                { if (it == null) DataState.UNAVAILABLE else DataState.OK },
                response = { if (it == null) "null" else "state=${it.supplicantState} rssi=${it.rssi} link_mbps=${it.linkSpeed}" }) { w.connectionInfo } else null
            val supplicant = info?.let { wifi ->
                tracedCall(
                    "android.local.WifiInfo.getSupplicantState",
                    { if (it != null && SupplicantState.isValidState(it)) DataState.CACHED else DataState.UNAVAILABLE },
                    response = { it?.name ?: "null" }) { wifi.supplicantState }
            }?.takeIf { SupplicantState.isValidState(it) }
            val connected = info?.takeIf {
                supplicant == SupplicantState.COMPLETED && it.networkId >= 0 &&
                        (wifiSignalFor == null || it.networkId == wifiSignalFor)
            }
            if (wifiSignalFor == null) {
                field("enabled", "Wi-Fi 已启用", active, detail = "切换中或两次返回不一致时不判定")
                field("status", "Wi-Fi 状态", state.takeIf { it in 0..3 }, detail = "0 关闭中，1 已关，2 开启中，3 已开")
                field("supplicant", "Wi-Fi 认证状态", supplicant)
                field("network", "Wi-Fi 网络编号", connected?.networkId)
                field(
                    "ssid", "已连接 Wi-Fi 名称", if (revealIdentifiers)
                        connected?.ssid?.takeUnless { it == "<unknown ssid>" || it == "0x" } else null, detail = nameNotice)
            }
            val rssi = connected?.let { wifi ->
                tracedCall(
                    "android.local.WifiInfo.getRssi",
                    { if (it > -127 && it <= 0) DataState.CACHED else DataState.UNAVAILABLE },
                    response = { it.toString() }) { wifi.rssi }
            }
            val linkSpeed = connected?.let { wifi ->
                tracedCall(
                    "android.local.WifiInfo.getLinkSpeed", { if (it > 0) DataState.CACHED else DataState.UNAVAILABLE },
                    response = { it.toString() }) { wifi.linkSpeed }
            }
            field("rssi", "Wi-Fi 信号强度", rssi?.takeIf { it > -127 && it <= 0 }, "dBm")
            field("speed", "Wi-Fi 链路速度", linkSpeed?.takeIf { it > 0 }, "Mbps")
            if (wifiSignalFor != null || !current()) return@section
            val lease = if (connected != null) {
                val dhcp = tracedCall(
                    "android.api.WifiManager.getDhcpInfo",
                    { if (it == null) DataState.UNAVAILABLE else DataState.CACHED },
                    response = { if (it == null) "null" else "lease_s=${it.leaseDuration} gateway_set=${it.gateway != 0} dns_set=${it.dns1 != 0 || it.dns2 != 0}" }) { w.dhcpInfo }
                dhcp?.let { leaseInfo ->
                    tracedCall(
                        "android.local.DhcpInfo.leaseDuration",
                        { if (it == -1 || it > 0) DataState.CACHED else DataState.UNAVAILABLE },
                        response = { it.toString() }) { leaseInfo.leaseDuration }
                }
            } else null
            field(
                "leaseSeconds", "DHCP 缓存租期", lease?.takeIf { it > 0 }, "秒",
                "缓存总时长，非剩余时间；不读取地址或服务器信息", DataState.CACHED
            )
            field(
                "leaseUnlimited", "DHCP 缓存租期不限", lease?.takeIf { it == -1 || it > 0 }?.let { it == -1 },
                state = DataState.CACHED
            )
        }


        if (wifiSignalFor != null) {
            val wifiRows = result[AndroidSection.WIFI]
            val status = AndroidSection.WIFI.stateId
            val failure = wifiRows?.get(status)
            if (wifiRows != null && failure != null && failure.state != DataState.DENIED) {
                wifiRows.remove(status)
                wifiRows["hu.wifi.rssi"] = failure.copy(id = "hu.wifi.rssi", label = "Wi-Fi 信号强度", unit = "dBm")
                wifiRows["hu.wifi.speed"] = failure.copy(id = "hu.wifi.speed", label = "Wi-Fi 链路速度", unit = "Mbps")
            }
        }
        var profileAdapter: BluetoothAdapter? = null
        section(AndroidSection.BLUETOOTH, "蓝牙", "BluetoothAdapter / BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED", Manifest.permission.BLUETOOTH) {
            val b = tracedCall(
                "android.api.BluetoothAdapter.getDefaultAdapter",
                { if (it == null) DataState.UNAVAILABLE else DataState.CACHED },
                response = { if (it == null) "null" else "adapter=present;contents=<omitted>" }) {
                BluetoothAdapter.getDefaultAdapter()
            } ?: return@section
            val sameFirmware = FirmwareCompatibility.vendorSupported
            val state = tracedCall(
                "android.api.BluetoothAdapter.getState",
                {
                    if (it in BluetoothAdapter.STATE_TURNING_ON..BluetoothAdapter.STATE_TURNING_OFF)
                        DataState.OK else DataState.UNAVAILABLE
                }, response = { it.toString() }) { b.state }

            fun bluetoothEnabled() = tracedCall(
                "android.api.BluetoothAdapter.isEnabled",
                { if (it) DataState.OK else DataState.UNAVAILABLE }, response = { it.toString() }) { b.isEnabled }

            val active = when (state) {
                BluetoothAdapter.STATE_ON -> if (bluetoothEnabled()) true else null
                BluetoothAdapter.STATE_OFF -> if (bluetoothEnabled()) null else false
                else -> null
            }

            val offUnconfirmed = sameFirmware && state == BluetoothAdapter.STATE_OFF
            val offNote = "同版关闭原码也用于服务失败回退，本次不确认蓝牙已关闭"
            field(
                "enabled", "系统报告蓝牙已启用", active.takeUnless { offUnconfirmed },
                detail = if (offUnconfirmed) offNote else "false 也可能是服务回退；切换中或两次返回不一致时不判定"
            )
            field(
                "state", "蓝牙状态",
                state.takeIf { !offUnconfirmed && it in BluetoothAdapter.STATE_OFF..BluetoothAdapter.STATE_TURNING_OFF },
                detail = if (offUnconfirmed) offNote else "10 已关或服务回退，11 开启中，12 已开，13 关闭中"
            )
            val scan = if (active == true) tracedCall(
                "android.api.BluetoothAdapter.getScanMode",
                {
                    if (it == BluetoothAdapter.SCAN_MODE_CONNECTABLE || it == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE)
                        DataState.OK else DataState.UNAVAILABLE
                }, response = { it.toString() }) { b.scanMode } else null
            field(
                "scan", "蓝牙可发现模式", scan?.takeIf {
                    (!sameFirmware && it == BluetoothAdapter.SCAN_MODE_NONE) ||
                            it == BluetoothAdapter.SCAN_MODE_CONNECTABLE || it == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE
                },
                detail = when {
                    active != true -> "本轮未确认蓝牙已启用，未读取可发现模式"
                    sameFirmware && scan == BluetoothAdapter.SCAN_MODE_NONE -> "同版正常未开放与服务回退同码，状态未确认"
                    else -> "20 未报告可连接或服务回退，21 可连接，23 可发现"
                }
            )
            val discovering = if (active == true) tracedCall(
                "android.api.BluetoothAdapter.isDiscovering",
                { if (it) DataState.OK else DataState.UNAVAILABLE }, response = { it.toString() }) { b.isDiscovering } else null
            field(
                "discovery", "系统报告正在发现设备", discovering.takeUnless { sameFirmware && it == false },
                detail = when {
                    active != true -> "本轮未确认蓝牙已启用，未读取发现状态"
                    sameFirmware && discovering == false -> "同版未在发现与服务回退同码，状态未确认；本应用未发起扫描"
                    else -> "false 也可能是服务回退；本应用未发起扫描"
                }
            )
            if (FirmwareCompatibility.vendorSupported) {
                field(
                    "connectionNotice", "蓝牙适配器最近总连接通知", plugs.adapterConnection?.takeIf { active == true },
                    state = DataState.CACHED, detail = "0 已断开，1 正在连接，2 已连接，3 正在断开；非特定设备、音频协议或播放状态"
                )
            }
            if (active == true) {


                if (bluetoothStatusOnly) {
                    profileAdapter = b
                    return@section
                }
                field("name", "蓝牙适配器名称", if (revealIdentifiers) b.name else null, detail = nameNotice)

                val paired = tracedCall(
                    "android.api.BluetoothAdapter.getBondedDevices",
                    { if (it.isNullOrEmpty()) DataState.UNAVAILABLE else DataState.CACHED },
                    response = { it?.let { "count=${it.size};devices=<omitted>" } ?: "null" }) { b.bondedDevices }
                    ?.takeIf { it.isNotEmpty() }
                    ?.sortedBy { it.address }
                field(
                    "paired", "系统最近报告的已配对设备数", paired?.size, state = DataState.CACHED,
                    detail = "仅最近一次非空系统配对缓存；空集与适配器未就绪无法区分，不表示已连接"
                )
                paired?.forEachIndexed { i, device ->
                    if (!current()) return@section
                    val label = "蓝牙设备 " + (i + 1)


                    val bond = tracedCall(
                        "android.api.BluetoothDevice.getBondState",
                        {
                            if (it == BluetoothDevice.BOND_BONDING || it == BluetoothDevice.BOND_BONDED)
                                DataState.CACHED else DataState.UNAVAILABLE
                        }, request = "list_index=$i",
                        response = { it.toString() }) { device.bondState }.takeIf {
                        it == BluetoothDevice.BOND_BONDING || it == BluetoothDevice.BOND_BONDED
                    }
                    field("device.$i.state", "$label 配对状态", bond, detail = "11 配对中，12 已配对；清单与状态冲突时不判定")
                    if (bond != BluetoothDevice.BOND_BONDED) return@forEachIndexed
                    field(
                        "device.$i.name", "$label 名称", if (revealIdentifiers) device.name else null,
                        state = DataState.CACHED, detail = nameNotice
                    )
                    val info = tracedCall(
                        "android.api.BluetoothDevice.getBluetoothClass",
                        { if (it == null) DataState.UNAVAILABLE else DataState.CACHED },
                        request = "device=<omitted>", response = { if (it == null) "null" else "BluetoothClass=present" }) {
                        device.bluetoothClass
                    }
                    field("device.$i.class", "$label 设备类别", info?.let { kind ->
                        tracedCall(
                            "android.local.BluetoothClass.getDeviceClass", { DataState.CACHED },
                            response = { it.toString() }) { kind.deviceClass }
                    }, state = DataState.CACHED)
                    if (!enableAudio) return@forEachIndexed
                    field(
                        "device.$i.audioClass", "$label 音频服务声明位", info?.hasService(BluetoothClass.Service.AUDIO),
                        state = DataState.CACHED, detail = "设备类别缓存，不推断 A2DP 支持情况"
                    )
                    field(
                        "device.$i.renderClass", "$label 输出服务声明位", info?.hasService(BluetoothClass.Service.RENDER),
                        state = DataState.CACHED, detail = "设备类别中的 RENDER 位，不限于音频，不表示当前输出路由"
                    )
                    field(
                        "device.$i.captureClass", "$label 采集服务声明位", info?.hasService(BluetoothClass.Service.CAPTURE),
                        state = DataState.CACHED, detail = "设备类别中的 CAPTURE 位，不代表有麦克风或正在采集"
                    )
                    if (!current()) return@section
                    val audio = linkedSetOf<BluetoothAudioService>()
                    val services = device.uuids?.joinToString(",") {
                        val id = it.uuid
                        BluetoothAudioService.fromUuid(id)?.let { service -> audio.add(service) }
                        if (revealIdentifiers || BluetoothAudioService.publicService(id)) id.toString() else "（已遮罩）"
                    }
                    field("device.$i.services", "$label 服务 UUID 缓存", services, state = DataState.CACHED)
                    field(
                        "device.$i.audioServices", "$label 音频服务缓存", audio.joinToString("、") { it.label },
                        state = DataState.CACHED, detail = "仅列出缓存中可识别的服务，不代表已连接；缺项不判为不支持"
                    )
                }
                profileAdapter = b
            }
        }
        section(AndroidSection.BLUETOOTH_PROFILES, "蓝牙", "BluetoothAdapter.getProfileConnectionState / BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED / BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED", Manifest.permission.BLUETOOTH) {


            val b = if (AndroidSection.BLUETOOTH in result) profileAdapter else
                BluetoothAdapter.getDefaultAdapter()?.takeIf { it.state == BluetoothAdapter.STATE_ON && it.isEnabled }
            for ([p, n] in listOf(BluetoothProfile.A2DP to "A2DP", BluetoothProfile.HEADSET to "耳机")) {
                if (!current()) return@section
                val status = b?.getProfileConnectionState(p)?.takeIf { it in 0..3 }
                field(
                    "$p", "蓝牙 $n", status,
                    detail = if (b != null) "0 断开或服务回退，1 连接中，2 已连接，3 断开中" else "蓝牙未就绪"
                )
                if (p == BluetoothProfile.A2DP && FirmwareCompatibility.vendorSupported) {
                    field(
                        "playing", "A2DP 最近播放通知", plugs.a2dpPlaying?.takeIf { status == BluetoothProfile.STATE_CONNECTED },
                        detail = "两种传输方向共用；不是当前音源、播放器身份或操作许可", state = DataState.CACHED
                    )
                }
                if (p == BluetoothProfile.HEADSET && FirmwareCompatibility.vendorSupported) {
                    field(
                        "headsetAudio", "蓝牙耳机音频链路通知", plugs.headsetAudio?.takeIf { status == BluetoothProfile.STATE_CONNECTED },
                        detail = "10 断开，11 连接中，12 已连接；不表示当前音频路由", state = DataState.CACHED
                    )
                }
            }
        }
        section(AndroidSection.USB, "USB", "UsbManager.getDeviceList / getAccessoryList / hasPermission / USB_STATE / USB_AUDIO_ACCESSORY_PLUG") {
            if (FirmwareCompatibility.vendorSupported) {
                val modeNote = "USB_STATE 最近的设备模式通知，不表示主机模式下的外设状态"
                field("mode.connected", "USB 设备模式已连接", plugs.usbConnected, detail = modeNote, state = DataState.CACHED)
                field("mode.configured", "USB 设备模式已配置", plugs.usbConfigured, detail = modeNote, state = DataState.CACHED)
                if (enableAudio) field(
                    "mode.audioSource", "USB 音频源功能已启用", plugs.usbAudioSource,
                    detail = "系统最近的功能标志，不代表附件已连接、可播放或已选为音源", state = DataState.CACHED
                )
            }
            if (usbModeOnly) return@section
            val u = app.getSystemService(Context.USB_SERVICE) as? UsbManager
            if (u == null) {
                field(AndroidSection.USB.stateKey, "USB", null, detail = "未取得 USB 管理服务")
                return@section
            }

            val devices = tracedCall(
                "android.api.UsbManager.getDeviceList",
                { if (it == null) DataState.UNAVAILABLE else DataState.OK },
                response = { it?.let { "count=${it.size}" } ?: "null" }) { u.deviceList }
                ?.values?.sortedBy { it.deviceId }
            field("count", "主机模式 USB 设备数", devices?.size)
            val specs = devices?.mapIndexed { i, d ->
                if (!current()) return@section
                "#" + (i + 1) + " VID=" + d.vendorId.toString(16) + " PID=" + d.productId.toString(16) +
                        " class=" + d.deviceClass + "/" + d.deviceSubclass + "/" + d.deviceProtocol + " 接口=" + d.interfaceCount
            }
            field("descriptors", "USB 设备描述符", specs?.joinToString(" · "), detail = "VID/PID 为十六进制，未打开设备")
            devices?.forEachIndexed { i, dev ->
                if (!current()) return@section
                val label = "USB #" + (i + 1)
                field("device.$i.id", "$label 系统设备号", dev.deviceId)
                field("device.$i.vid", "$label 厂商 ID", dev.vendorId)
                field("device.$i.pid", "$label 产品 ID", dev.productId)
                var audioInterfaces = 0
                var controlDescriptors = 0
                var streamingDescriptors = 0
                var midiDescriptors = 0
                var isoIn = 0
                var isoOut = 0
                for (j in 0 until dev.interfaceCount) {
                    if (!current()) return@section
                    val intf = dev.getInterface(j)

                    val audio = enableAudio && intf.interfaceClass == UsbConstants.USB_CLASS_AUDIO

                    if (audio) {
                        audioInterfaces++
                        when (intf.interfaceSubclass) {
                            1 -> controlDescriptors++
                            2 -> streamingDescriptors++
                            3 -> midiDescriptors++
                        }
                    }
                    val title = label + " 接口 " + intf.id
                    field("device.$i.if.$j", title, intf.interfaceClass.toString() + "/" + intf.interfaceSubclass + "/" + intf.interfaceProtocol)
                    for (k in 0 until intf.endpointCount) {
                        if (!current()) return@section
                        val ep = intf.getEndpoint(k)
                        if (audio && ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC) {
                            when (ep.direction) {
                                UsbConstants.USB_DIR_IN -> isoIn++
                                UsbConstants.USB_DIR_OUT -> isoOut++
                            }
                        }

                        val usage = if (audio && intf.interfaceSubclass == 2 && ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC) {
                            if (ep.endpointNumber == 0 || ep.attributes !in 0..0x3f) "；描述符异常，不判定"
                            else when (ep.attributes and 0x30) {
                                0x00 -> "；音频流等时数据"
                                0x10 -> "；显式反馈，非音频数据"
                                0x20 -> "；隐式反馈数据"
                                else -> "；用途保留，不判定"
                            }
                        } else ""
                        field(
                            "device.$i.if.$j.ep.$k", title + " 端点 " + ep.endpointNumber,
                            "address=" + ep.address + " attributes=" + ep.attributes + " maxPacketSize=" + ep.maxPacketSize +
                                    " interval=" + ep.interval + " direction=" + ep.direction + " type=" + ep.type,
                            detail = "方向 0 OUT、128 IN；类型 0 控制、1 等时、2 批量、3 中断$usage"
                        )
                    }
                }
                if (enableAudio) field(
                    "device.$i.audio.interfaces", "$label 音频类接口数", audioInterfaces.takeIf { dev.interfaceCount > 0 },
                    detail = "仅当前设备可见的接口描述符；音频类还可含控制和 MIDI 接口，不表示可以播放"
                )
                if (audioInterfaces > 0) {
                    val role = "按当前可见音频类接口描述符的子类计数；不代表硬件数量或正在播放"
                    field("device.$i.audio.control", "$label 音频控制描述符数", controlDescriptors, detail = role)
                    field("device.$i.audio.streaming", "$label 音频流描述符数", streamingDescriptors, detail = role)
                    field("device.$i.audio.midi", "$label MIDI 描述符数", midiDescriptors, detail = role)
                    val note = "计入音频类全部等时端点，含反馈；非可播放音源数，未打开设备"
                    field("device.$i.audio.isoIn", "$label 音频类等时端点数（设备到主机）", isoIn, detail = note)
                    field("device.$i.audio.isoOut", "$label 音频类等时端点数（主机到设备）", isoOut, detail = note)
                }
            }
            if (!current()) return@section
            val accessories = tracedCall(
                "android.api.UsbManager.getAccessoryList",
                { if (it.isNullOrEmpty()) DataState.UNAVAILABLE else DataState.OK },
                response = { it?.let { "count=${it.size}" } ?: "null" }) { u.accessoryList }
            field("accessory", "附件模式设备数", accessories?.size, detail = "未连接附件或系统未返回列表时无法区分")

            fun accessField(key: String, label: String, access: Boolean?) {
                val note = when (access) {
                    true -> "系统报告本应用已有访问权限；未打开设备或申请权限"
                    false -> "未确认访问权限：未授权与服务调用失败无法区分"
                    null -> "系统拒绝本次权限查询，不能据此判定已有权限"
                }
                field(
                    key, label, access?.takeIf { it }, detail = note,
                    state = if (access == null) DataState.DENIED else DataState.OK
                )
            }
            devices?.forEachIndexed { i, dev ->
                if (!current()) return@section
                val access = try {
                    u.hasPermission(dev)
                } catch (caught: SecurityException) {
                    ReadTrace.failure(caught)
                    null
                }
                accessField("access.device.$i", "USB #${i + 1} 本应用已有访问权限", access)
            }
            accessories?.forEachIndexed { i, item ->
                if (!current()) return@section
                val label = "附件 #" + (i + 1)
                field("accessory.$i.make", "$label 厂商", item.manufacturer)
                field("accessory.$i.model", "$label 型号", item.model)
                field("accessory.$i.version", "$label 版本", item.version)
                val access = try {
                    u.hasPermission(item)
                } catch (caught: SecurityException) {
                    ReadTrace.failure(caught)
                    null
                }
                accessField("access.accessory.$i", "$label 本应用已有访问权限", access)
            }
        }
        section(AndroidSection.GPS, "GPS", "LocationManager.getLastKnownLocation / getProviders / getProvider / getBestProvider", Manifest.permission.ACCESS_FINE_LOCATION) {
            val lm = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return@section
            val gps = LocationManager.GPS_PROVIDER
            fun providerLabel(name: String) = when (name) {
                LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER -> name
                else -> "<other provider>"
            }

            fun providers(value: List<String>?): String = value?.joinToString(prefix = "[", postfix = "]") {
                providerLabel(it)
            } ?: "null"

            val available = tracedCall(
                "android.api.LocationManager.getAllProviders",
                { if (it == null) DataState.UNAVAILABLE else DataState.CACHED }, response = ::providers
            ) {
                lm.allProviders
            }?.contains(gps)
            field("provider", "存在 GPS 提供方", available)
            val enabled = if (available == true) tracedCall(
                "android.api.LocationManager.isProviderEnabled",
                { DataState.CACHED }, request = "provider=$gps", response = { it.toString() }) {
                lm.isProviderEnabled(gps)
            } else null
            field("enabled", "GPS 提供方启用", enabled)

            if (showLocationDetails) {
                if (!current()) return@section
                val loc = if (available == true) tracedCall(
                    "android.api.LocationManager.getLastKnownLocation",
                    { if (it == null) DataState.UNAVAILABLE else DataState.CACHED }, request = "provider=gps",
                    response = { if (it == null) "null" else "location=present accuracy_set=${it.hasAccuracy()} speed_set=${it.hasSpeed()}" }) {
                    lm.getLastKnownLocation(gps)
                } else null
                val time = loc?.time?.takeIf { it > 0 }
                val tick = loc?.elapsedRealtimeNanos?.takeIf { it > 0 }
                val age = tick?.let { (SystemClock.elapsedRealtimeNanos() - it).takeIf { d -> d >= 0 }?.div(1000000) }
                fun fix(k: String, n: String, v: Any?, u: String? = null) {
                    val note = when {
                        loc == null -> "没有可用的 GPS 缓存"
                        v == null -> "定位记录缺少有效字段"
                        else -> "上次定位缓存，未请求更新"
                    }
                    field(k, n, v, u, note, DataState.CACHED, time)
                }

                val hasSpeed = loc?.hasSpeed()
                val hasBearing = loc?.hasBearing()
                val hasAccuracy = loc?.hasAccuracy()
                val hasAltitude = loc?.hasAltitude()
                fix("latitude", "上次定位纬度", loc?.latitude?.takeIf { it.isFinite() && it in -90.0..90.0 }, "°")
                fix("longitude", "上次定位经度", loc?.longitude?.takeIf { it.isFinite() && it in -180.0..180.0 }, "°")
                fix("time", "上次定位时间", time, "Unix ms")
                fix("age", "定位缓存年龄", age, "ms")
                fix("hasSpeed", "缓存标记包含速度", hasSpeed)
                fix("hasBearing", "缓存标记包含航向", hasBearing)
                fix("hasAccuracy", "缓存标记包含水平精度", hasAccuracy)
                fix("hasAltitude", "缓存标记包含海拔", hasAltitude)
                fix("speed", "上次定位速度", loc?.takeIf { hasSpeed == true }?.speed?.takeIf { it.isFinite() && it >= 0 }, "m/s")
                fix("heading", "上次定位航向", loc?.takeIf { hasBearing == true }?.bearing?.takeIf { it.isFinite() && it >= 0 && it < 360 }, "°")
                fix("accuracy", "上次定位水平精度", loc?.takeIf { hasAccuracy == true }?.accuracy?.takeIf { it.isFinite() && it >= 0 }, "m")
                fix("altitude", "上次定位海拔", loc?.takeIf { hasAltitude == true }?.altitude?.takeIf { it.isFinite() }, "m")
            } else {
                field(AndroidSection.GPS.stateKey, "定位缓存", null, detail = "未开启位置详情，未读取定位缓存")
            }
            if (!current()) return@section
            val enabledProviders = tracedCall(
                "android.api.LocationManager.getProviders",
                { if (it == null) DataState.UNAVAILABLE else DataState.CACHED },
                request = "enabledOnly=true", response = ::providers
            ) { lm.getProviders(true) }
            field(
                "enabledCount", "已启用定位提供方数量", enabledProviders?.size,
                detail = "系统当前可见数量，含非 GPS 提供方；未启动定位"
            )
            val fine = Criteria().apply { accuracy = Criteria.ACCURACY_FINE }
            val preferred = tracedCall(
                "android.api.LocationManager.getBestProvider",
                { if (it == null) DataState.UNAVAILABLE else DataState.CACHED },
                request = "accuracy=FINE;enabledOnly=true",
                response = { it?.let(::providerLabel) ?: "null" }) { lm.getBestProvider(fine, true) }
            field(
                "preferred", "精细定位条件下首选 GPS", preferred?.let { it == gps },
                detail = "仅查询已启用提供方的选择结果，不启动定位"
            )
            val provider = if (available == true) tracedCall(
                "android.api.LocationManager.getProvider",
                { if (it == null) DataState.UNAVAILABLE else DataState.CACHED }, request = "provider=$gps",
                response = { if (it == null) "null" else "provider=$gps;capabilities follow" }) { lm.getProvider(gps) } else null
            if (provider != null) {
                fun <T> capability(method: String, read: () -> T): T =
                    tracedCall(
                        "android.local.LocationProvider.$method", { DataState.CACHED },
                        request = "provider=$gps", response = { it.toString() }, read = read
                    )
                field(
                    "capability.accuracy", "GPS 提供方精度等级", capability("getAccuracy") { provider.accuracy },
                    detail = "1 精细，2 粗略；非定位误差"
                )
                field(
                    "capability.power", "GPS 提供方功耗等级", capability("getPowerRequirement") { provider.powerRequirement },
                    detail = "1 低，2 中，3 高"
                )
                field("capability.satellite", "GPS 需要卫星", capability("requiresSatellite") { provider.requiresSatellite() })
                field("capability.network", "GPS 需要网络", capability("requiresNetwork") { provider.requiresNetwork() })
                field("capability.cell", "GPS 需要蜂窝网络", capability("requiresCell") { provider.requiresCell() })
                field("capability.cost", "GPS 提供方声明有费用", capability("hasMonetaryCost") { provider.hasMonetaryCost() })
                field("capability.speed", "GPS 支持速度", capability("supportsSpeed") { provider.supportsSpeed() })
                field("capability.bearing", "GPS 支持航向", capability("supportsBearing") { provider.supportsBearing() })
                field("capability.altitude", "GPS 支持海拔", capability("supportsAltitude") { provider.supportsAltitude() })
            }
        }
        systemCapabilities()
        applicationCapabilities()
        mediaCapabilities(audioReady)
        audioCodecs()
        audioEffects()
        if (!current()) return emptyMap()


        val grants = result[AndroidSection.APPLICATION]
        fun denied(permission: String) = grants?.get("hu.application.granted.$permission")?.value == "false"
        fun deny(
            section: AndroidSection, group: String, permission: String,
            state: DataState = DataState.DENIED, source: String = "Android"
        ) {
            val row = Reading(
                section.stateId, group + "权限", group, null,
                state = state, source = source, detail = "未能确认授权，已清除对应数据：$permission"
            )
            result[section] = linkedMapOf(row.id to row)
        }

        val permissions = selection.isEmpty() || AndroidSection.APPLICATION in selection


        val bt = Manifest.permission.BLUETOOTH
        val adapter = AndroidSection.BLUETOOTH
        val profiles = AndroidSection.BLUETOOTH_PROFILES
        if (denied(bt) || result[adapter]?.get(adapter.stateId)?.state == DataState.DENIED ||
            result[profiles]?.get(profiles.stateId)?.state == DataState.DENIED ||
            (profiles in result && !(try {
                permissionGranted(bt)
            } catch (caught: RuntimeException) {
                ReadTrace.failure(caught)
                false
            }))
        ) {
            deny(adapter, "蓝牙", bt)
            if (enableAudio) deny(profiles, "蓝牙", bt)
        }
        val wifi = Manifest.permission.ACCESS_WIFI_STATE
        if (denied(wifi) || (AndroidSection.WIFI in result && !(try {
                permissionGranted(wifi)
            } catch (caught: RuntimeException) {
                ReadTrace.failure(caught)
                false
            }))
        )
            deny(AndroidSection.WIFI, "Wi-Fi", wifi)
        if (permissions) {
            if (denied(Manifest.permission.ACCESS_NETWORK_STATE)) {
                deny(AndroidSection.NETWORK, "网络", Manifest.permission.ACCESS_NETWORK_STATE)
                deny(AndroidSection.NETWORKS, "网络", Manifest.permission.ACCESS_NETWORK_STATE)
            }
        }

        val fine = Manifest.permission.ACCESS_FINE_LOCATION
        val checkFix = showLocationDetails && (permissions || AndroidSection.GPS in selection)
        val blockedFix = when {
            denied(fine) -> DataState.DENIED
            !checkFix -> null
            else -> try {
                when (permissionResult(fine, securityFailure = DataState.ERROR)) {
                    PackageManager.PERMISSION_GRANTED -> null
                    PackageManager.PERMISSION_DENIED -> DataState.DENIED
                    else -> DataState.ERROR
                }
            } catch (caught: RuntimeException) {
                ReadTrace.failure(caught)
                DataState.ERROR
            }
        }
        if (blockedFix != null) deny(AndroidSection.GPS, "GPS", fine, blockedFix,
            if (blockedFix == DataState.ERROR) APP_PERMISSION_QUERY_SOURCE else "Android")
        else if (location?.get() == false && (permissions || AndroidSection.GPS in selection))
            deny(AndroidSection.GPS, "GPS", fine, if (locationDenied.get()) DataState.DENIED else DataState.ERROR)
        return result
    }

    private fun applicationCapabilities() {
        section(AndroidSection.APPLICATION, "应用权限", "PackageManager / current package") {
            val pm = app.packageManager
            fun enabledPolicy(id: String, title: String, code: Int?, detail: String) {
                val state = when {
                    code == null -> DataState.UNAVAILABLE
                    FirmwareCompatibility.vendorSupported -> enabledSettingState(code)
                    code in 0..3 -> DataState.OK
                    else -> DataState.UNAVAILABLE
                }
                field(id, title, code.takeIf { state == DataState.OK }, state = state, detail = detail)
            }

            val declared: Set<String>
            try {
                val own = tracedCall(
                    "android.api.PackageManager.getApplicationInfo", { DataState.OK },
                    request = "package=self;flags=0", response = { "enabled=${it.enabled};targetApi=${it.targetSdkVersion}" }) {
                    pm.getApplicationInfo(app.packageName, 0)
                }
                field("enabled", "本应用已启用", own.enabled)
                field("targetApi", "本应用目标 API", own.targetSdkVersion)
                val appPolicy = tracedCall(
                    "android.api.PackageManager.getApplicationEnabledSetting", ::enabledSettingState,
                    request = "package=self", response = { it.toString() }) { pm.getApplicationEnabledSetting(app.packageName) }
                enabledPolicy(
                    "enabledSetting", "本应用启用策略", appPolicy,
                    detail = "0 默认或服务回退，1 启用，2 停用，3 用户停用"
                )
                declared = AppPermissions.declared(app, trace)
            } catch (caught: PackageManager.NameNotFoundException) {
                ReadTrace.failure(caught)
                field(AndroidSection.APPLICATION.stateKey, "本应用信息", null, detail = "系统无法提供当前应用的包信息")
                return@section
            }
            for (name in AppPermissions.names) {
                if (!current()) return@section
                val label = name.substringAfterLast('.')
                val requested = name in declared
                field("declared.$name", "$label · 本应用已声明", requested)
                val status = AppPermissions.status(app, name, declared, trace)
                field(
                    "granted.$name", "$label · 系统已授予", status.state == PermissionState.GRANTED,
                    detail = "仅查询本应用，不申请权限；授权不代表厂商服务接受调用"
                )
                if (!requested) continue
                val level = try {
                    tracedCall(
                        "android.api.PackageManager.getPermissionInfo", { DataState.OK },
                        request = "permission=$name;flags=0", response = { it.toString() }) {
                        pm.getPermissionInfo(name, 0).protectionLevel
                    }
                } catch (caught: PackageManager.NameNotFoundException) {
                    ReadTrace.failure(caught)
                    null
                }
                field(
                    "protection.$name", "$label · 保护级别", level,
                    detail = "平台权限位图；低 4 位为基础级别，保留附加标志"
                )
            }
            if (!current()) return@section


            try {
                val own = app.packageName
                val entry = tracedCall(
                    "android.api.PackageManager.getLaunchIntentForPackage",
                    { if (it == null) DataState.UNAVAILABLE else DataState.OK }, request = "package=self",
                    response = { if (it == null) "null" else "intent_present=true" }) { pm.getLaunchIntentForPackage(own) }
                    ?.component?.takeIf { it.packageName == own }
                field(
                    "launchResolved", "本应用入口可解析", entry != null,
                    detail = "仅解析本应用入口，不代表已启动或能够启动"
                )
                if (!current()) return@section
                val info = if (entry == null) null else try {
                    tracedCall(
                        "android.api.PackageManager.getActivityInfo",
                        { if (it == null) DataState.UNAVAILABLE else DataState.OK }, request = "component=self_entry;flags=0",
                        response = { if (it == null) "self_entry=unconfirmed" else "orientation=${it.screenOrientation};launchMode=${it.launchMode}" }) {
                        pm.getActivityInfo(entry, 0)?.takeIf { it.packageName == own }
                    }
                } catch (caught: PackageManager.NameNotFoundException) {
                    ReadTrace.failure(caught)
                    null
                }
                field(
                    "entryOrientation", "本应用入口方向策略", info?.screenOrientation?.takeIf { it in -1..10 },
                    detail = "入口声明值，-1 未指定；不是当前显示器方向"
                )
                val launchMode = info?.launchMode
                val knownLaunchMode = launchMode?.takeIf { it in ActivityInfo.LAUNCH_MULTIPLE..ActivityInfo.LAUNCH_SINGLE_INSTANCE }
                field(
                    "entryLaunchMode", "本应用入口启动模式", knownLaunchMode,
                    state = when {
                        knownLaunchMode != null -> DataState.CACHED
                        launchMode == null || !FirmwareCompatibility.vendorSupported -> DataState.UNAVAILABLE
                        else -> DataState.INVALID
                    },
                    detail = "0 标准，1 栈顶复用，2 单任务，3 独立实例；仅声明，不代表已启动或允许启动"
                )
                if (!current()) return@section
                val policy = if (entry == null || info == null) null else
                    tracedCall(
                        "android.api.PackageManager.getComponentEnabledSetting", ::enabledSettingState,
                        request = "component=self_entry", response = { it.toString() }) { pm.getComponentEnabledSetting(entry) }
                enabledPolicy(
                    "entryEnabledSetting", "本应用入口启用策略", policy,
                    detail = "0 使用声明或服务回退，1 启用，2 停用，3 用户停用；不代表实际运行状态"
                )
            } catch (caught: SecurityException) {
                ReadTrace.failure(caught)

                field(
                    if (rows.isEmpty()) AndroidSection.APPLICATION.stateKey else "error", "本应用入口", null,
                    state = DataState.DENIED, detail = "系统拒绝查询本应用入口"
                )
            }
        }
    }

    private fun mediaCapabilities(audioReady: Boolean?) {
        section(AndroidSection.MEDIA_KEYS, "音频", "KeyCharacterMap.deviceHasKeys") {
            val keys = listOf(
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to "播放或暂停", KeyEvent.KEYCODE_MEDIA_PLAY to "播放",
                KeyEvent.KEYCODE_MEDIA_PAUSE to "暂停", KeyEvent.KEYCODE_MEDIA_STOP to "停止",
                KeyEvent.KEYCODE_MEDIA_PREVIOUS to "上一项", KeyEvent.KEYCODE_MEDIA_NEXT to "下一项",
                KeyEvent.KEYCODE_MEDIA_REWIND to "快退", KeyEvent.KEYCODE_MEDIA_FAST_FORWARD to "快进",
                KeyEvent.KEYCODE_MEDIA_EJECT to "弹出", KeyEvent.KEYCODE_MEDIA_CLOSE to "关闭托盘",
                KeyEvent.KEYCODE_VOLUME_UP to "音量加", KeyEvent.KEYCODE_VOLUME_DOWN to "音量减",
                KeyEvent.KEYCODE_VOLUME_MUTE to "音量静音", KeyEvent.KEYCODE_MUTE to "麦克风静音",
                KeyEvent.KEYCODE_HEADSETHOOK to "耳机按键", KeyEvent.KEYCODE_MUSIC to "音乐",
                KeyEvent.KEYCODE_MEDIA_RECORD to "录音"
            )
            val found = KeyCharacterMap.deviceHasKeys(IntArray(keys.size) { keys[it].first }) ?: return@section

            val usable = found.size == keys.size && found.any { it }
            val note = if (usable) "仅系统声明的按键能力；不监听、不注入按键"
            else "无媒体键报告或查询失败，无法区分；不判定面板按键是否存在"
            keys.forEachIndexed { i, [code, label] ->
                field("$code", "媒体按键 · $label", if (usable) found[i] else null, detail = note)
            }
        }
        section(AndroidSection.AUDIO_POLICY, "音频", "AudioManager.getVibrateSetting / shouldVibrate / Settings.System.getString") {


            val resolver = app.contentResolver
            val clicks = Settings.System.getString(resolver, Settings.System.SOUND_EFFECTS_ENABLED)
            field(
                "soundEffects", "系统按键音效配置", when (clicks) {
                    "1" -> true; "0" -> false; else -> null
                },
                state = DataState.CACHED, detail = "按键等系统提示音开关，不表示当前正在播放音效"
            )
            if (!current()) return@section
            val ringer = Settings.System.getString(resolver, Settings.System.MODE_RINGER_STREAMS_AFFECTED)
            field(
                "ringerStreams", "铃声模式影响的音频流位图", ringer?.toIntOrNull()?.takeIf { it >= 0 },
                state = DataState.CACHED, detail = "第 n 位对应流 n；仅本用户保存的策略，不表示当前铃声模式"
            )
            if (!current()) return@section
            val mute = Settings.System.getString(resolver, Settings.System.MUTE_STREAMS_AFFECTED)
            field(
                "muteStreams", "静音请求影响的音频流位图", mute?.toIntOrNull()?.takeIf { it >= 0 },
                state = DataState.CACHED, detail = "第 n 位对应流 n；仅本用户保存的策略，不表示当前静音状态"
            )
            if (!current()) return@section
            if (FirmwareCompatibility.vendorSupported) {


                val music = Settings.System.getString(resolver, STORED_MUSIC_LEVEL)
                field(
                    "storedMusic", "音乐流默认输出保存档位", music?.toIntOrNull()?.takeIf { it in 0..15 },
                    state = DataState.CACHED, detail = "仅流 3 无设备后缀的保存值，不是当前音量"
                )
                if (!current()) return@section
                val sco = Settings.System.getString(resolver, STORED_SCO_LEVEL)
                field(
                    "storedSco", "蓝牙 SCO 默认输出保存档位", sco?.toIntOrNull()?.takeIf { it in 0..15 },
                    state = DataState.CACHED, detail = "仅流 6 无设备后缀的保存值，不是当前音量，也不表示已连接"
                )
                if (!current()) return@section
            }

            if (automatic || audioReady == false) return@section
            val a = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@section

            if (audioReady == null && a.mode !in AudioManager.MODE_NORMAL..AudioManager.MODE_IN_COMMUNICATION) return@section

            @Suppress("DEPRECATION")
            for ([kind, label] in listOf(AudioManager.VIBRATE_TYPE_RINGER to "铃声", AudioManager.VIBRATE_TYPE_NOTIFICATION to "通知")) {
                if (!current()) return@section
                val setting = a.getVibrateSetting(kind)
                val state = when (setting) {
                    AudioManager.VIBRATE_SETTING_ON, AudioManager.VIBRATE_SETTING_ONLY_SILENT -> DataState.OK
                    AudioManager.VIBRATE_SETTING_OFF -> DataState.UNAVAILABLE
                    else -> DataState.INVALID
                }
                field(
                    "$kind.setting", label + "振动设置", setting.takeIf { state == DataState.OK }, state = state,
                    detail = "旧式策略：1 开启，2 仅振动模式；0 不能区分关闭、无振动器或服务回退"
                )
                if (!current()) return@section
                field(
                    "$kind.allowed", label + "策略允许振动", a.shouldVibrate(kind).takeIf { it },
                    detail = "仅确认允许；否与服务回退重合，不触发振动"
                )
            }
        }
    }

    private fun audioEffects() {
        section(AndroidSection.AUDIO_EFFECTS, "音频", "AudioEffect.queryEffects") {
            val effects = AudioEffect.queryEffects() ?: return@section
            field("count", "系统音效实现数量", effects.size, detail = "只读注册表；未创建、开启或修改任何音效")
            effects.forEachIndexed { i, effect ->
                if (!current()) return@section
                val label = "音效 #${i + 1} "
                field("$i.name", label + "名称", effect.name)
                field("$i.implementor", label + "提供方", effect.implementor)


                val type = effect.type?.takeUnless { it == AndroidAudioEffectType.placeholder }
                val kind = type?.let { AndroidAudioEffectType.fromUuid(it) }
                field(
                    "$i.type", label + "类型 UUID", type, detail = when {
                        type == null -> "未返回有效类型，忽略空类型占位值"
                        kind == null -> "保留未识别的类型，不按名称推断能力"
                        else -> kind.label + " · 系统音效注册信息，不代表正在启用"
                    }
                )
                field("$i.uuid", label + "实现 UUID", effect.uuid)
                field("$i.mode", label + "连接方式", effect.connectMode, detail = "系统声明，不代表当前启用")
            }
        }
    }

    private fun audioCodecs() {
        section(AndroidSection.AUDIO_CODECS, "音频", "MediaCodecList") {
            val total = MediaCodecList.getCodecCount()
            if (total <= 0) return@section
            var count = 0
            for (index in 0 until total) {
                if (!current()) return@section
                val codec = MediaCodecList.getCodecInfoAt(index)
                val types = codec.supportedTypes.filter { it.startsWith("audio/", ignoreCase = true) }
                if (types.isEmpty()) continue
                val encoder = codec.isEncoder
                val role = if (encoder) "编码器" else "解码器"
                field("$count.name", "音频$role #${count + 1}", codec.name)
                field(
                    "$count.encoder", "音频$role #${count + 1} 编码方向", encoder,
                    detail = "true 为编码器，false 为解码器；仅系统注册信息，不表示硬件加速或运行中"
                )
                field("$count.mime", "音频$role #${count + 1} 格式", types.joinToString(", "))
                count++
            }
            field("count", "系统声明的音频编解码器数量", count, detail = "仅媒体注册表元数据；未启动编解码器")
        }
    }

    private fun systemCapabilities() {
        section(AndroidSection.PLATFORM, "系统", "PackageManager.hasSystemFeature / getSystemSharedLibraryNames / isSafeMode") {
            val manager = app.packageManager
            for ([name, label] in listOf(
                PackageManager.FEATURE_AUDIO_LOW_LATENCY to "低延迟音频", PackageManager.FEATURE_MICROPHONE to "麦克风",
                PackageManager.FEATURE_BLUETOOTH to "蓝牙", PackageManager.FEATURE_USB_HOST to "USB 主机",
                PackageManager.FEATURE_USB_ACCESSORY to "USB 附件"
            )) {
                if (!current()) return@section
                if (!enableAudio && (name == PackageManager.FEATURE_AUDIO_LOW_LATENCY ||
                            name == PackageManager.FEATURE_MICROPHONE)
                ) continue
                val supported = tracedCall(
                    "android.api.PackageManager.hasSystemFeature", { DataState.OK },
                    request = "name=$name", response = { it.toString() }) { manager.hasSystemFeature(name) }
                field(
                    "feature.$name", "系统声明 · $label", supported,
                    detail = "仅系统能力声明，不启动音频会话、蓝牙发现或 USB 访问"
                )
            }
            val safeMode = tracedCall(
                "android.api.PackageManager.isSafeMode", { DataState.CACHED },
                response = { it.toString() }) { manager.isSafeMode }
            field(
                "safeMode", "系统安全模式", safeMode, state = DataState.CACHED,
                detail = "应用进程内的 PackageManager 可缓存此值"
            )
            val libraries = tracedCall(
                "android.api.PackageManager.getSystemSharedLibraryNames",
                { if (it == null) DataState.UNAVAILABLE else DataState.OK },
                response = { names ->
                    names?.joinToString(prefix = "[", postfix = "]") { name ->
                        if (name.startsWith("android.") || name.startsWith("java.") || name.startsWith("javax.")) name
                        else "<non-platform name omitted>"
                    } ?: "null"
                }) { manager.systemSharedLibraryNames }?.distinct()?.sorted()
            field("libraryCount", "平台共享库数量", libraries?.size)
            field("libraries", "平台共享库名称", libraries?.joinToString(", "), detail = "仅平台库清单，未枚举已安装应用")
        }
        section(AndroidSection.FEATURES, "系统", "PackageManager.getSystemAvailableFeatures") {
            val features = tracedCall(
                "android.api.PackageManager.getSystemAvailableFeatures",
                { if (it == null) DataState.UNAVAILABLE else DataState.OK },
                response = { entries ->
                    entries?.joinToString(prefix = "[", postfix = "]") { entry ->
                        val name = entry.name
                        when {
                            name == null -> "gles=${entry.reqGlEsVersion}"
                            name.startsWith("android.hardware.") || name.startsWith("android.software.") -> name
                            else -> "<non-platform name omitted>"
                        }
                    } ?: "null"
                }) { app.packageManager.systemAvailableFeatures } ?: return@section
            val names = features.mapNotNull { it.name }.distinct().sorted()
            field("count", "系统声明的命名能力数", names.size)
            field("names", "系统能力列表", names.joinToString(", "), detail = "仅系统声明，不表示设备已启用或已授权")
            val gl = features.firstOrNull { it.name == null && it.reqGlEsVersion != FeatureInfo.GL_ES_VERSION_UNDEFINED }
            field("gles", "系统声明的 OpenGL ES 版本", gl?.glEsVersion)
        }
        section(AndroidSection.UI, "显示", "UiModeManager / Resources.configuration / ACTION_DOCK_EVENT / Settings.System.getString") {


            val config = tracedCall(
                "android.local.Resources.getConfiguration", { DataState.CACHED },
                response = {
                    "ui=${it.uiMode};font=${it.fontScale};dp=${it.screenWidthDp}x${it.screenHeightDp};sw=${it.smallestScreenWidthDp};" +
                            "layout=${it.screenLayout};ori=${it.orientation};touch=${it.touchscreen};key=${it.keyboard};" +
                            "nav=${it.navigation};hide=${it.keyboardHidden}/${it.hardKeyboardHidden}/${it.navigationHidden}"
                }) { Configuration(app.resources.configuration) }
            val resourceMode = config.uiMode and Configuration.UI_MODE_TYPE_MASK
            field(
                "resourceMode", "应用界面资源类型", resourceMode.takeIf { it in 1..5 }, state = DataState.CACHED,
                detail = "来自当前应用资源配置，不是 UiModeManager 调用成功的证明"
            )
            field(
                "night", "当前资源使用夜间模式", when (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) {
                    Configuration.UI_MODE_NIGHT_YES -> true
                    Configuration.UI_MODE_NIGHT_NO -> false
                    else -> null
                }, state = DataState.CACHED
            )
            field("fontScale", "字体缩放", config.fontScale.takeIf { it.isFinite() && it > 0 }, state = DataState.CACHED)
            field("widthDp", "本应用资源宽度", config.screenWidthDp.takeIf { it > 0 }, "dp", state = DataState.CACHED)
            field("heightDp", "本应用资源高度", config.screenHeightDp.takeIf { it > 0 }, "dp", state = DataState.CACHED)
            field(
                "smallestWidthDp", "本应用资源最小宽度", config.smallestScreenWidthDp.takeIf { it > 0 }, "dp",
                detail = "系统用于选择 sw 资源的最小宽度，不等于当前窗口宽度", state = DataState.CACHED
            )
            val size = config.screenLayout and Configuration.SCREENLAYOUT_SIZE_MASK
            val sizeClass = when (size) {
                Configuration.SCREENLAYOUT_SIZE_SMALL -> "small"
                Configuration.SCREENLAYOUT_SIZE_NORMAL -> "normal"
                Configuration.SCREENLAYOUT_SIZE_LARGE -> "large"
                Configuration.SCREENLAYOUT_SIZE_XLARGE -> "xlarge"
                else -> null
            }
            field(
                "screenSizeClass", "屏幕资源大小分类", sizeClass,
                state = if (sizeClass == null && size != Configuration.SCREENLAYOUT_SIZE_UNDEFINED) DataState.INVALID else DataState.CACHED,
                detail = "本应用资源使用的大小分类，不代表面板物理尺寸"
            )
            val length = config.screenLayout and Configuration.SCREENLAYOUT_LONG_MASK
            val longLayout = when (length) {
                Configuration.SCREENLAYOUT_LONG_NO -> false
                Configuration.SCREENLAYOUT_LONG_YES -> true
                else -> null
            }
            field(
                "longScreenLayout", "长屏资源分类", longLayout,
                state = if (longLayout == null && length != Configuration.SCREENLAYOUT_LONG_UNDEFINED) DataState.INVALID else DataState.CACHED,
                detail = "本应用资源使用的 long/notlong 分类，不等于实测宽高比"
            )
            val direction = config.screenLayout and Configuration.SCREENLAYOUT_LAYOUTDIR_MASK
            val layoutDirection = when (direction) {
                Configuration.SCREENLAYOUT_LAYOUTDIR_LTR -> "LTR"
                Configuration.SCREENLAYOUT_LAYOUTDIR_RTL -> "RTL"
                else -> null
            }
            field(
                "layoutDirection", "布局资源方向", layoutDirection,
                state = if (layoutDirection == null && direction != Configuration.SCREENLAYOUT_LAYOUTDIR_UNDEFINED)
                    DataState.INVALID else DataState.CACHED,
                detail = "当前应用资源配置的从左到右或从右到左，不代表窗口已经镜像"
            )
            field(
                "orientation", "界面方向", config.orientation.takeIf { it in 1..3 }, state = DataState.CACHED,
                detail = "应用资源配置：1 纵向，2 横向，3 方形；非设备姿态"
            )
            field(
                "touchscreen", "触控类型", config.touchscreen.takeIf { it in 1..3 }, state = DataState.CACHED,
                detail = "应用资源配置：1 无触控，2 触笔，3 手指；不采集触控内容"
            )
            field(
                "keyboard", "键盘类型", config.keyboard.takeIf { it in 1..3 }, state = DataState.CACHED,
                detail = "应用资源配置：1 无键盘，2 全键盘，3 十二键"
            )
            field(
                "navigation", "方向输入类型", config.navigation.takeIf { it in 1..4 }, state = DataState.CACHED,
                detail = "应用资源配置：1 无，2 方向键，3 轨迹球，4 滚轮"
            )
            field(
                "keyboardHidden", "键盘输入隐藏", when (config.keyboardHidden) {
                    Configuration.KEYBOARDHIDDEN_YES -> true
                    Configuration.KEYBOARDHIDDEN_NO -> false
                    else -> null
                }, state = DataState.CACHED, detail = "应用资源配置，含软键盘可用性；不代表输入法窗口正在显示"
            )
            field(
                "hardKeyboardHidden", "实体键盘隐藏", when (config.hardKeyboardHidden) {
                    Configuration.HARDKEYBOARDHIDDEN_YES -> true
                    Configuration.HARDKEYBOARDHIDDEN_NO -> false
                    else -> null
                }, state = DataState.CACHED, detail = "应用资源配置，不据此判断面板上有无实体按键"
            )
            field(
                "navigationHidden", "方向输入设备隐藏", when (config.navigationHidden) {
                    Configuration.NAVIGATIONHIDDEN_YES -> true
                    Configuration.NAVIGATIONHIDDEN_NO -> false
                    else -> null
                }, state = DataState.CACHED, detail = "方向键等输入设备的资源配置，不是地图导航或系统导航栏"
            )
            if (current() && FirmwareCompatibility.vendorSupported) {
                var failure: DataState? = null
                val dock = if (automatic && plugs.dockSeen) plugs.dock else try {
                    tracedCall(
                        "android.api.Context.registerReceiver.dockSticky",
                        { if (it == null) DataState.UNAVAILABLE else DataState.CACHED },
                        request = "receiver=null;action=${Intent.ACTION_DOCK_EVENT}",
                        response = { it?.toString() ?: "null" }) {
                        PlugState.dockState(app.registerReceiver(null, IntentFilter(Intent.ACTION_DOCK_EVENT)))
                    }
                } catch (caught: SecurityException) {
                    ReadTrace.failure(caught)
                    failure = DataState.DENIED; null
                } catch (caught: RuntimeException) {
                    ReadTrace.failure(caught)
                    failure = DataState.ERROR; null
                }
                field(
                    "dock", "系统底座状态", dock, state = failure ?: DataState.CACHED,
                    detail = "0 未停靠，1 桌面，2 车载，3 低端桌面，4 高端桌面；仅为缓存，不代表当前音频路由"
                )
            }
            if (!current()) return@section
            var failure: DataState? = null
            var mode: Int? = null
            var night: Int? = null
            try {
                val manager = app.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager


                if (manager != null) {
                    night = tracedCall("android.api.UiModeManager.getNightMode", {
                        when (it) {
                            in 0..2 -> DataState.OK
                            -1 -> DataState.UNAVAILABLE
                            else -> DataState.INVALID
                        }
                    }, response = { it.toString() }) { manager.nightMode }.takeIf { it in 0..2 }
                    val live = tracedCall("android.api.UiModeManager.getCurrentModeType", {
                        when {
                            it !in 1..5 -> DataState.INVALID
                            it == Configuration.UI_MODE_TYPE_NORMAL || it != resourceMode -> DataState.UNAVAILABLE
                            else -> DataState.OK
                        }
                    }, response = { it.toString() }) { manager.currentModeType }
                    mode = live.takeIf {
                        it in 1..5 && it == resourceMode &&
                                (it != Configuration.UI_MODE_TYPE_NORMAL || (!FirmwareCompatibility.vendorSupported && night != null))
                    }
                }
            } catch (caught: SecurityException) {
                ReadTrace.failure(caught)
                failure = DataState.DENIED
            } catch (caught: RuntimeException) {
                ReadTrace.failure(caught)
                failure = DataState.ERROR
            }
            field(
                "mode", "界面类型", mode, state = failure ?: DataState.OK,
                detail = if (FirmwareCompatibility.vendorSupported)
                    "须与应用配置相符；普通模式原码 1 与框架回退无法区分，应用资源类型单独显示"
                else "1 普通，2 桌面，3 车载，4 电视，5 家电；须与应用配置相符"
            )
            field(
                "nightMode", "夜间模式策略", night, state = if (night != null) DataState.OK else failure ?: DataState.OK,
                detail = "0 自动，1 关闭，2 开启"
            )
            if (!current()) return@section
            val brightness = try {
                tracedCall(
                    "android.api.Settings.System.getString",
                    {
                        if (it == null) DataState.UNAVAILABLE else if (it.toIntOrNull()?.let { n -> n in 0..255 } == true)
                            DataState.CACHED else DataState.INVALID
                    }, request = "key=${Settings.System.SCREEN_BRIGHTNESS}",
                    response = { it?.let { v -> if (v.toIntOrNull()?.let { n -> n in 0..255 } == true) v else "value=<omitted>" } ?: "null" }) {
                    Settings.System.getString(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
                }
            } catch (caught: SecurityException) {
                ReadTrace.failure(caught)
                field(
                    "storedBrightness", "Android 保存的屏幕亮度", null, state = DataState.DENIED,
                    detail = "系统拒绝读取当前用户的亮度设置"
                )
                return@section
            } catch (caught: RuntimeException) {
                ReadTrace.failure(caught)
                field(
                    "storedBrightness", "Android 保存的屏幕亮度", null, state = DataState.ERROR,
                    detail = "亮度设置读取失败"
                )
                return@section
            }
            val level = brightness?.toIntOrNull()?.takeIf { it in 0..255 }
            field(
                "storedBrightness", "Android 保存的屏幕亮度", level,
                state = if (brightness != null && level == null) DataState.INVALID else DataState.CACHED,
                detail = "Android 保存值 0–255，不是面板实测亮度或原厂昼夜档位"
            )
            if (!current()) return@section
            val modeKey = Settings.System.SCREEN_BRIGHTNESS_MODE
            val modeLabel = "Android 保存的亮度模式"
            fun brightnessMode(value: String?): Int? = when (val code = value?.toIntOrNull()) {
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
                Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC -> code

                else -> null
            }

            val rawMode = try {
                tracedCall("android.api.Settings.System.getString", { value ->
                    when {
                        value == null -> DataState.UNAVAILABLE
                        brightnessMode(value) == null -> DataState.INVALID
                        else -> DataState.CACHED
                    }
                }, request = "key=$modeKey", response = { value ->
                    if (value == null) "null" else brightnessMode(value)?.toString() ?: "value=<omitted>"
                }) { Settings.System.getString(app.contentResolver, modeKey) }
            } catch (caught: SecurityException) {
                ReadTrace.failure(caught)
                field(
                    "storedBrightnessMode", modeLabel, null, state = DataState.DENIED,
                    detail = "系统拒绝读取当前用户的亮度模式"
                )
                return@section
            } catch (caught: RuntimeException) {
                ReadTrace.failure(caught)
                field(
                    "storedBrightnessMode", modeLabel, null, state = DataState.ERROR,
                    detail = "亮度模式读取失败"
                )
                return@section
            }
            val storedMode = brightnessMode(rawMode)
            field(
                "storedBrightnessMode", modeLabel, storedMode,
                state = if (rawMode != null && storedMode == null) DataState.INVALID else DataState.CACHED,
                detail = "0 手动，1 自动；只表示 Android 保存的设置，不证明自动调光正在运行"
            )
        }
        section(AndroidSection.VIBRATOR, "系统", "Vibrator.hasVibrator") {
            val present = (app.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)?.let { vibrator ->
                tracedCall(
                    "android.api.Vibrator.hasVibrator", { if (it) DataState.OK else DataState.UNAVAILABLE },
                    response = { it.toString() }) { vibrator.hasVibrator() }
            }
            field(
                "present", "系统报告有振动器", present?.takeIf { it },
                detail = "否值与系统振动服务不可用无法区分；未触发振动"
            )
        }
        section(AndroidSection.INPUT, "输入设备", "InputManager.getInputDeviceIds / getInputDevice / InputDevice.getKeyCharacterMap") {
            val manager = app.getSystemService(Context.INPUT_SERVICE) as? InputManager ?: return@section


            val ids = tracedCall(
                "android.api.InputManager.getInputDeviceIds", { DataState.CACHED },
                response = { "count=${it.size};ids=<omitted>" }) { manager.inputDeviceIds }.sortedArray()
            field("count", "输入设备数量", ids.size, state = DataState.CACHED)
            field(
                "ids", "输入设备编号", ids.joinToString(","), state = DataState.CACHED,
                detail = "本次连接的系统编号；不读按键、触摸内容和设备名称"
            )
            val sourceKinds = listOf(
                InputDevice.SOURCE_CLASS_BUTTON to "按键类",
                InputDevice.SOURCE_CLASS_POINTER to "指针类", InputDevice.SOURCE_CLASS_TRACKBALL to "轨迹球导航类",
                InputDevice.SOURCE_CLASS_POSITION to "绝对定位类", InputDevice.SOURCE_CLASS_JOYSTICK to "摇杆类"
            )
            val knownKinds = sourceKinds.fold(0) { mask, [bit, _] -> mask or bit }
            var reportedKinds = 0
            var allReported = ids.isNotEmpty()
            for ([i, id] in ids.withIndex()) {
                if (!current()) return@section
                val device = tracedCall(
                    "android.api.InputManager.getInputDevice",
                    { if (it == null) DataState.UNAVAILABLE else DataState.CACHED }, request = "list_index=$i",
                    response = { if (it == null) "null" else "sources=${it.sources} keyboard_type=${it.keyboardType}" }) {
                    manager.getInputDevice(id)
                }?.takeIf { it.id == id }
                val sources = device?.sources?.takeUnless { it == InputDevice.SOURCE_UNKNOWN }
                val kinds = (sources ?: 0) and knownKinds
                if (kinds == 0) allReported = false
                reportedKinds = reportedKinds or kinds
                val label = "输入设备 #$id "
                val keyboard = device?.keyboardType?.takeIf {
                    it in InputDevice.KEYBOARD_TYPE_NONE..InputDevice.KEYBOARD_TYPE_ALPHABETIC
                }
                field(
                    "device.$i.sources", label + "来源位图", sources,
                    state = DataState.CACHED
                )
                field("device.$i.keyboard", label + "键盘类型", keyboard, state = DataState.CACHED, detail = "0 无，1 非字母，2 字母")
                if (keyboard != null && keyboard != InputDevice.KEYBOARD_TYPE_NONE) {
                    val map = device.keyCharacterMap?.let { keyMap ->
                        tracedCall(
                            "android.native.KeyCharacterMap.getKeyboardType",
                            {
                                if (it in KeyCharacterMap.NUMERIC..KeyCharacterMap.SPECIAL_FUNCTION)
                                    DataState.CACHED else DataState.INVALID
                            },
                            response = { it.toString() }) { keyMap.keyboardType }
                    }?.takeIf { it in KeyCharacterMap.NUMERIC..KeyCharacterMap.SPECIAL_FUNCTION }
                    field(
                        "device.$i.keyMap", label + "键图类型", map, state = DataState.CACHED,
                        detail = "1 数字，2 预测，3 字母，4 完整，5 专用功能；不表示该设备具备特定媒体键"
                    )
                }
                field("device.$i.virtual", label + "虚拟设备", device?.isVirtual, state = DataState.CACHED)
                val axes = device?.let { input ->
                    tracedCall(
                        "android.local.InputDevice.getMotionRanges",
                        { if (it.isNullOrEmpty()) DataState.UNAVAILABLE else DataState.CACHED },
                        request = "list_index=$i",
                        response = { it?.ifEmpty { "[]" } ?: "null" }) {
                        input.motionRanges?.joinToString("；") {
                            "axis=${it.axis} src=${it.source} [${it.min},${it.max}] flat=${it.flat} fuzz=${it.fuzz}"
                        }
                    }
                }
                field("device.$i.axes", label + "轴能力", axes,
                    state = DataState.CACHED, detail = "系统声明的范围和误差，不采集输入事件")
            }
            if (!current()) return@section
            val classes = if (allReported) sourceKinds.filter { [bit, _] -> (reportedKinds and bit) != 0 }
                .joinToString("、") { it.second } else null
            field(
                "sourceClasses", "输入对象报告的来源大类", classes, state = DataState.CACHED,
                detail = "仅含缓存对象报告的已知类别；不含编号、名称或输入事件"
            )
        }
        section(AndroidSection.NETWORKS, "网络", "ConnectivityManager.getAllNetworkInfo / getNetworkInfo", Manifest.permission.ACCESS_NETWORK_STATE) {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@section
            val networks = tracedCall(
                "android.api.ConnectivityManager.getAllNetworkInfo",
                { if (it == null) DataState.UNAVAILABLE else DataState.CACHED },
                response = { it?.let { "count=${it.size} connected=${it.count { network -> network.isConnected }}" } ?: "null" }) { cm.allNetworkInfo }
            field("count", "平台网络条目数", networks?.size, detail = "含断开的网络类型；不读取连接标识和地址")
            if (networks == null) {

                for ([type, label] in listOf(
                    ConnectivityManager.TYPE_WIFI to "Wi-Fi",
                    ConnectivityManager.TYPE_BLUETOOTH to "蓝牙网络", ConnectivityManager.TYPE_ETHERNET to "以太网"
                )) {
                    if (!current()) return@section
                    val info = tracedCall(
                        "android.api.ConnectivityManager.getNetworkInfo",
                        { if (it == null) DataState.UNAVAILABLE else DataState.CACHED }, request = "type=$type",
                        response = { if (it == null) "null" else "type=${it.type} state=${it.state} available=${it.isAvailable} connected=${it.isConnected}" }) {
                        cm.getNetworkInfo(type)
                    }?.takeIf { it.type == type && it.known() }
                    field(
                        "fallback.$type", label + "连接状态", info?.localDetailedState(),
                        detail = "批量读取不可用，按类型查询；空返回不能判作已断开"
                    )
                }
                return@section
            }
            networks.forEachIndexed { i, info ->
                if (info == null) return@forEachIndexed
                val label = "网络 #${i + 1} "
                field("$i.type", label + "类型", info.typeName)
                val known = info.takeIf { it.known() }
                field("$i.available", label + "可用", known?.let { networkFlag("isAvailable") { it.isAvailable } })
                field("$i.detail", label + "连接状态", known?.localDetailedState())
                field("$i.roaming", label + "漫游", known?.let { networkFlag("isRoaming") { it.isRoaming } })
                field("$i.failover", label + "备用连接切换", known?.let { networkFlag("isFailover") { it.isFailover } })
            }
        }
        section(AndroidSection.TRAFFIC, "网络统计", "TrafficStats") {
            fun traffic(method: String, request: String = "()", read: () -> Long): Long =
                tracedCall(
                    "android.api.TrafficStats.$method", { if (it >= 0L) DataState.OK else DataState.UNAVAILABLE },
                    request = request, response = { it.toString() }, read = read
                )

            fun counter(key: String, label: String, n: Long, unit: String = "B") =
                field(key, label, n.takeIf { it >= 0L }, unit, detail = "Android 累计流量计数，非实时速率")
            counter("rxBytes", "系统接收字节", traffic("getTotalRxBytes") { TrafficStats.getTotalRxBytes() })
            counter("txBytes", "系统发送字节", traffic("getTotalTxBytes") { TrafficStats.getTotalTxBytes() })
            counter("rxPackets", "系统接收包数", traffic("getTotalRxPackets") { TrafficStats.getTotalRxPackets() }, "包")
            counter("txPackets", "系统发送包数", traffic("getTotalTxPackets") { TrafficStats.getTotalTxPackets() }, "包")
            val uid = android.os.Process.myUid()
            counter("uidRx", "当前应用 UID 接收字节", traffic("getUidRxBytes", "uid=self") { TrafficStats.getUidRxBytes(uid) })
            counter("uidTx", "当前应用 UID 发送字节", traffic("getUidTxBytes", "uid=self") { TrafficStats.getUidTxBytes(uid) })
            counter("uidRxPackets", "当前应用 UID 接收包数", traffic("getUidRxPackets", "uid=self") { TrafficStats.getUidRxPackets(uid) }, "包")
            counter("uidTxPackets", "当前应用 UID 发送包数", traffic("getUidTxPackets", "uid=self") { TrafficStats.getUidTxPackets(uid) }, "包")
        }
    }
}
