
package com.ohyooo.my16ada.sdk

import android.content.Context
import android.view.SurfaceView
import com.ohyooo.my16ada.sdk.audio.AudioCommand
import com.ohyooo.my16ada.sdk.audio.AudioHardware
import com.ohyooo.my16ada.sdk.audio.AudioPowerReport
import com.ohyooo.my16ada.sdk.audio.AudioResult
import com.ohyooo.my16ada.sdk.audio.BluetoothAudioFeatures
import com.ohyooo.my16ada.sdk.audio.DiscInsertion
import com.ohyooo.my16ada.sdk.audio.SoundChanges
import com.ohyooo.my16ada.sdk.audio.SoundSettings
import com.ohyooo.my16ada.sdk.audio.directRequest
import com.ohyooo.my16ada.sdk.database.avDatabaseFieldEnabled
import com.ohyooo.my16ada.sdk.headunit.AndroidSection
import com.ohyooo.my16ada.sdk.telemetry.CPU_ONLINE_PATH
import com.ohyooo.my16ada.sdk.telemetry.CPU_ONLINE_READING_ID
import com.ohyooo.my16ada.sdk.vehicle.VehicleDecoder
import java.io.Closeable
import java.util.concurrent.CancellationException


public enum class UpdateMode(public val label: String) {
    CALLBACK("数据回调"),
    NOTIFICATION("事件通知"),
    REQUEST_CALLBACK("请求后回调"),
    CALLBACK_AND_QUERY("回调与单次查询"),
    CALLBACK_WITH_FALLBACK("回调与轮询回退"),
    POLLING("预览期间轮询"),
    SNAPSHOT("单次查询"),
    LISTENER("监听管理"),
    DECLARATION("仅声明")
}

public data class CatalogGroup(val group: String, val count: Int, val offset: Int)


public enum class ContextAudioRead { STATUS, PRESETS, STATIONS }


public data class CatalogAudioFacts(
    val power: AudioPowerReport?, val hardware: AudioHardware?, val bluetooth: BluetoothAudioFeatures?,
    val disc: DiscInsertion?, val settings: SoundSettings?, val speedVolume: VehicleDecoder.SpeedVolume?,
    val loudnessCode: Int?, val changes: SoundChanges?,
)


public enum class CatalogMeasurement(public val operationId: String) {
    IG_VOLTAGE("vehicle.mitsubishi.93"),
    MAIN_BOARD_TEMPERATURE("hu.unit.8");

    public val permission: Permission = Permission.ALLOW
    public val updateMode: UpdateMode = UpdateMode.REQUEST_CALLBACK
}

internal enum class ReadGate(val note: String, val state: DataState? = null) {
    UNKNOWN_ENTRY("unknown_interface"),
    NOT_IMPLEMENT("not_implement"),
    SU_DISABLED("su_disabled", DataState.DENIED),
    SESSION_INACTIVE("session_inactive", DataState.UNAVAILABLE),
    SYSTEM_DENIED("system_permission_denied", DataState.DENIED),
    SYSTEM_UNCONFIRMED("system_permission_unconfirmed")
}

private val directCatalogSize = interfaceGroups.last().let { it.offset + it.count }
private val listenerDeclarationOffset = directCatalogSize + PUBLIC_ASSOCIATION_COUNT
private val listenerDeclarations = listOf(
    sensorListenerDeclaration("d7017478c680c7971b6f165d", "registerListener",
        "(Landroid/hardware/SensorEventListener;Landroid/hardware/Sensor;ILandroid/os/Handler;)Z", "REGISTER"),
    sensorListenerDeclaration("9a64dc9a91324d363315c959", "unregisterListener",
        "(Landroid/hardware/SensorEventListener;Landroid/hardware/Sensor;)V", "UNREGISTER")
)

private fun sensorListenerDeclaration(id: String, name: String, signature: String, operation: String) =
    CatalogEntry(id, "导航与传感器", "AndroidAPI", name,
        "APP/framework/framework.odex Landroid/hardware/SensorManager;", signature,
        "APP/framework/framework.odex", "JVM_SIGNATURE_PARSED", "DECLARED_ONLY", "", operation = operation)

private val lastAssociationsOffset = listenerDeclarationOffset + listenerDeclarations.size
private val systemStatsOffset = lastAssociationsOffset + publicSummaryEntries.size
private const val STORED_BRIGHTNESS = "hu.ui.storedBrightness"
private const val STORED_BRIGHTNESS_MODE = "hu.ui.storedBrightnessMode"
private val systemStatsEntries = listOf(
    CatalogEntry(CPU_ONLINE_READING_ID, "系统与电源", "LinuxRead", "系统在线 CPU 列表",
        "Linux procfs/sysfs", CPU_ONLINE_PATH, "sdk/src/main/kotlin/com/ohyooo/my16ada/sdk/telemetry/TelemetryProvider.kt",
        "LINUX_ABI_PARSED", "IMPLEMENTED", "telemetry", listOf(CPU_ONLINE_READING_ID), "start_or_manual_refresh", "", "QUERY"),
    CatalogEntry("linux.vm", "系统与电源", "LinuxRead", "虚拟内存与系统块 I/O 事件",
        "Linux procfs/sysfs", "/proc/vmstat", "sdk/src/main/kotlin/com/ohyooo/my16ada/sdk/telemetry/TelemetryProvider.kt",
        "LINUX_ABI_PARSED", "IMPLEMENTED", "telemetry", listOf("linux.vm"), "start_or_manual_refresh", "", "QUERY"),
    CatalogEntry("linux.io.mmcblk0", "系统与电源", "LinuxRead", "mmcblk0 整盘统计",
        "Linux procfs/sysfs", "/proc/diskstats", "sdk/src/main/kotlin/com/ohyooo/my16ada/sdk/telemetry/TelemetryProvider.kt",
        "LINUX_ABI_PARSED", "IMPLEMENTED", "telemetry", listOf("linux.io.mmcblk0"), "start_or_manual_refresh", "", "QUERY"),
    CatalogEntry("android.resources.screenLayout", "系统与电源", "AndroidAPI", "getConfiguration（应用屏幕资源分类）",
        "APP/framework/framework.odex Landroid/content/res/Resources;", "()Landroid/content/res/Configuration;",
        "sdk/src/main/kotlin/com/ohyooo/my16ada/sdk/headunit/SystemReadings.kt", "PUBLIC_API_READ", "IMPLEMENTED", "headunit",
        listOf("hu.ui.screenSizeClass", "hu.ui.longScreenLayout", "hu.ui.layoutDirection"),
        "start_or_manual_refresh", "", "QUERY"),
    CatalogEntry("android.systemClock.uptimeMillis", "系统与电源", "AndroidAPI", "uptimeMillis（不含深度休眠）",
        "APP/framework/framework.odex Landroid/os/SystemClock;", "()J",
        "sdk/src/main/kotlin/com/ohyooo/my16ada/sdk/headunit/SystemReadings.kt", "PUBLIC_API_READ", "IMPLEMENTED", "headunit",
        listOf("hu.runtime.awake"), "start_or_manual_refresh", "", "QUERY"),
    CatalogEntry("android.settings.screenBrightness", "系统与电源", "AndroidAPI", "getString（保存的亮度及模式）",
        "APP/framework/framework.odex Landroid/provider/Settings\$System;", "(Landroid/content/ContentResolver;Ljava/lang/String;)Ljava/lang/String;",
        "sdk/src/main/kotlin/com/ohyooo/my16ada/sdk/headunit/SystemReadings.kt", "PUBLIC_API_READ", "IMPLEMENTED", "headunit",
        listOf(STORED_BRIGHTNESS, STORED_BRIGHTNESS_MODE), "start_or_manual_refresh", "", "QUERY")
)
private val vendorStaticOffset = systemStatsOffset + systemStatsEntries.size
private val catalogGroups = buildList {
    addAll(interfaceGroups)
    add(CatalogGroup(InterfaceCatalog.PUBLIC_ASSOCIATIONS, PUBLIC_ASSOCIATION_COUNT, directCatalogSize))
    add(CatalogGroup("传感器监听声明", listenerDeclarations.size, listenerDeclarationOffset))
    add(CatalogGroup("配对和提供方摘要", publicSummaryEntries.size, lastAssociationsOffset))
    add(CatalogGroup("系统统计补充", systemStatsEntries.size, systemStatsOffset))
    add(CatalogGroup(VENDOR_STATIC_GROUP, VENDOR_STATIC_COUNT, vendorStaticOffset))
}

private fun catalogAt(index: Int): CatalogEntry = when {
    index < directCatalogSize -> interfaceAt(index)
    index < listenerDeclarationOffset -> publicAssociationAt(index - directCatalogSize)
    index < lastAssociationsOffset -> listenerDeclarations[index - listenerDeclarationOffset]
    index >= vendorStaticOffset -> vendorStaticAt(index - vendorStaticOffset)
    index >= systemStatsOffset -> systemStatsEntries[index - systemStatsOffset]
    else -> publicSummaryEntries[index - lastAssociationsOffset]
}

private fun enumeratedSensor(key: String) = key == "hu.sensor.count" ||
    (key.startsWith("hu.sensor.") && (key.endsWith(".descriptor") || key.contains(".descriptor.device")))


private fun sensorSample(key: String): Boolean {
    if (!key.startsWith("hu.sensor.")) return false
    val end = key.indexOf('.', "hu.sensor.".length)
    return end >= 0 && end + 1 < key.length && key[end + 1] in '0'..'9'
}

public fun accuracySample(key: String): Boolean = key.startsWith("hu.sensor.65541.") && sensorSample(key)

public fun Reading.fromCpuMask(): Boolean =
    id.startsWith("linux.cpu") && id.endsWith(".online") && id != CPU_ONLINE_READING_ID &&
        source == CPU_ONLINE_PATH


public fun Reading.isReceiptOnly(): Boolean =
    id.endsWith(".subscription") || id.endsWith(".connection") ||
        id == "hu.snapshot.state" || id == "hu.sensors.state" || callbackReceipt?.hasPayload == false



private fun avSelectors(code: Int): ((Int) -> Boolean)? = when (code) {

    9, 29, 94 -> { a -> a == 0 || a == 1 || a == 11 }
    11, 20, 22 -> { a -> a == 0 }
    24 -> { a -> a == 0 || a == 11 || a == 14 || a == 18 || a == 19 || a == 255 }
    39, 165, 208, 230 -> { a ->
        a in 0..2 || a in 10..11 || a in 14..19 || a == 27 || a in 35..38 ||
            a == 40 || a == 42 || a == 44 || a == 45
    }
    48 -> { a -> a in 0..11 }
    67 -> { a -> a == 2 }
    71 -> { a -> a == 3 || a == 7 || a == 8 || a == 10 }
    79 -> { a ->
        val option = a % 100
        (a / 100 in 0..1 || a / 100 == 11) && (option in 0..4 || option in 14..16 || option == 20)
    }

    106 -> { a -> a in 100..11410 && (a / 100) % 10 in 1..4 && a % 100 <= 10 }
    108 -> { a -> a in 0..3 }

    109 -> { a -> a in 14..19 || a == 27 || a == 35 || a == 40 || a == 44 || a == 45 }
    110 -> { a -> a == 6 || a == 44 || a == 106 || a == 144 || a == 1106 || a == 1144 }
    117 -> { a -> when (a / 100) {
        4, 5, 8, 10, 20 -> a % 100 <= 11
        7 -> a % 100 <= 2
        14 -> a % 100 <= 40
        else -> false
    } }
    139, 140 -> { a -> a == 0 || a == 9 || a == 41 }
    164 -> { a -> a == 0 || a == 14 || a == 18 || a == 19 || a == 255 }
    184 -> { a -> a in 0..15 }
    185 -> { a -> a == 3 || a == 4 || a == 5 || a == 8 || a == 12 || a == 31 ||
        a == 52 || a == 54 || a == 55 || a == 64 || a == 68 }

    188 -> { a -> a == 0 || a in 2..3 || a in 5..7 || a in 9..13 || a in 18..19 }
    203 -> { a -> a == 0 || a == 1 || a == 11 || a == 14 || a == 42 }
    206 -> { a -> a == 255 }
    212 -> { a -> a == 27 || a == 40 || a == 44 }
    else -> null
}


public fun avSelectorEnabled(code: Int, arg: Int?): Boolean =
    arg != null && avSelectors(code)?.invoke(arg) == true

internal fun avQueryRestriction(code: Int): String? = when (code) {
    40 -> "查询会读取上次 USB 设备序列号，未调用"
    168 -> "原厂服务可能重试约 20 秒，批量刷新未调用；配置来源见 hu.unit.33.71，不展示路径或推断标识"
    else -> null
}

internal fun avSpeechReadLimit(code: Int): String? = when (code) {
    1, 20, 22 -> null
    2 -> "自定义替换词不纳入批量读取"
    5, 6, 23 -> "不查询语音词库文件路径"
    12, 19 -> "不从媒体或电台词库随机抽取语音示例"
    else -> "仅查询词典状态"
}



private val callbackLinks = mapOf(
    "vehicle.mitsubishi.103" to listOf("vehicle.cpu.229.callback.156"),
    "vehicle.mitsubishi.93" to listOf("vehicle.mitsubishi.91.callback.1"),
    "hu.unit.8" to listOf("hu.unit.8.event.1"),
    "hu.camera.78" to listOf("hu.camera.76.event.1"),
    "hu.camera.79" to listOf("hu.camera.76.event.1"),
    "hu.alert.8" to listOf("hu.alert.6.event.1"),
    "hu.display.19" to listOf("hu.display.49.event.1"),
    "hu.unit.53" to listOf("hu.unit.5.event.1"),
    "hu.road.1" to listOf("hu.road.22.event.2"),
    "hu.road.3" to listOf("hu.road.22.event.5"),
    "hu.acura.31" to listOf("hu.acura.9.event.1"),
    "hu.carplay.11" to listOf("hu.carplay.2.event.10", "hu.carplay.31.event.2"),
    "hu.av.13" to listOf("hu.av.1.event.1", "hu.av.3.event.1")
)

public data class CatalogEntry(
    val id: String, val group: String, val kind: String, val name: String,
    val scope: String, val signature: String, val source: String,
    val parseState: String, val accessState: String, val provider: String,
    val readingPrefixes: List<String> = emptyList(), val trigger: String = "",
    val requiredPermission: String = "", val operation: String = ""
) {

    public val updateMode: UpdateMode
        get() = when {
            accessState != "IMPLEMENTED" || readRestriction() != null -> UpdateMode.DECLARATION
            operation == "CALLBACK" -> if (isNotificationOnly()) UpdateMode.NOTIFICATION else UpdateMode.CALLBACK
            operationId == "hu.unit.8" || operationId == "vehicle.mitsubishi.93" -> UpdateMode.REQUEST_CALLBACK
            operation == "REGISTER" || operation == "UNREGISTER" ||
                operation == "SUBSCRIBE" || operation == "UNSUBSCRIBE" -> UpdateMode.LISTENER
            operation != "QUERY" || readingPrefixes.isEmpty() -> UpdateMode.DECLARATION
            else -> when (operationId) {
                "hu.camera.79" -> UpdateMode.CALLBACK_WITH_FALLBACK
                "hu.camera.165", "hu.camera.182", "hu.av.201" -> UpdateMode.POLLING
                else -> if (callbackPrefixes.isEmpty()) UpdateMode.SNAPSHOT else UpdateMode.CALLBACK_AND_QUERY
            }
        }

    private val operationId: String? get() = readingPrefixes.singleOrNull()


    public val callbackPrefixes: List<String>
        get() = when {
            accessState != "IMPLEMENTED" -> emptyList()
            operation == "CALLBACK" -> readingPrefixes
            readingPrefixes.firstOrNull() == "vehicle.mitsubishi.13.0" ->
                readingPrefixes.map { "vehicle.mitsubishi.1.${it.substringAfterLast('.')}.callback.1" }
            else -> callbackLinks[operationId].orEmpty()
        }


    public fun isNotificationOnly(): Boolean {
        if (operation != "CALLBACK") return false
        if (signature.endsWith("()V")) return true
        return when (readingPrefixes.singleOrNull()) {
            "hu.carplay.2.event.7", "hu.carplay.35.event.1" -> name == "onHelpnetDataReceived"
            "hu.hft.155.event.1" -> name == "onStartRecording"
            "hu.hft.155.event.2" -> name == "onEndRecording"
            "hu.hft.155.event.3" -> name == "onErrorRecording"
            else -> false
        }
    }


    public fun readRestriction(): String? {
        if (kind != "Binder" || operation != "QUERY") return null
        val key = readingPrefixes.singleOrNull() ?: return null
        if (key == "hu.av.40") return avQueryRestriction(40)
        if (!key.startsWith("hu.avspeech.")) return null
        return key.substring("hu.avspeech.".length).substringBefore('.').toIntOrNull()?.let(::avSpeechReadLimit)
    }


    public fun hasDirectReadings(): Boolean = accessState == "IMPLEMENTED" && readingPrefixes.isNotEmpty() &&
        (kind == "Binder" || kind == "AndroidAPI" || kind == "LinuxRead") &&
        ((operation == "QUERY" && readRestriction() == null) || (operation == "CALLBACK" && !isNotificationOnly()))


    public fun channelFilter(): ((String) -> Boolean)? {
        if (kind == "Binder" && operation == "QUERY") {
            val prefix = readingPrefixes.singleOrNull() ?: return null
            if (prefix == "database.Av.2") {
                val sub = "$prefix."
                return { key ->
                    key == prefix || (key.startsWith(sub) &&
                        key.substring(sub.length).toIntOrNull()?.let(::avDatabaseFieldEnabled) == true)
                }
            }
            if (!prefix.startsWith("hu.av.")) return null
            val code = prefix.substring("hu.av.".length).toIntOrNull() ?: return null
            val accepts = avSelectors(code) ?: return null
            val compound = when (code) {
                9, 11, 29, 48, 109, 110, 206 -> true
                else -> false
            }
            val sub = "$prefix."
            return { key ->
                when {
                    key == prefix -> true
                    !key.startsWith(sub) -> false
                    else -> {
                        val suffix = key.substring(sub.length)
                        val selector = if (compound) suffix.substringBefore('.') else suffix
                        val arg = selector.toIntOrNull()
                        arg != null && arg.toString() == selector && accepts(arg) &&
                            (!compound || (!suffix.endsWith('.') && ".." !in suffix))
                    }
                }
            }
        }
        if (id == CPU_ONLINE_READING_ID && kind == "LinuxRead" && provider == "telemetry" &&
            signature == CPU_ONLINE_PATH) return { key -> key == CPU_ONLINE_READING_ID }
        if (kind == "LinuxRead" && provider == "telemetry" && signature == "/proc/stat")
            return { key -> key == "linux.cpu" || key.startsWith("linux.cpu.cpu") || key.startsWith("linux.cpu.stat.") }
        if (kind != "AndroidAPI") return null
        return when (id) {
            "android.settings.screenBrightness" -> { key -> key == STORED_BRIGHTNESS || key == STORED_BRIGHTNESS_MODE }
            "63e3ea8dbbb26899ffa132d5" -> { key -> key.startsWith("hu.storage.") && key.endsWith(".usable") }
            "6468f8cacc21f049a2fe5ebe" -> { key -> key.startsWith("hu.storage.data.") }
            "2c35253355d9e16ee43fe8f8" -> ::enumeratedSensor
            "4065a405a22d925a78b145b5" -> { key -> sensorSample(key) && !key.startsWith("hu.sensor.65541.") }
            "195e40be6783bba2f009074f" -> ::sensorSample
            "0cb8b1821c9beb0043793cad" -> { key ->
                key == "hu.ram.total" || key == "hu.ram.avail" || key == "hu.ram.threshold" || key == "hu.ram.low"
            }
            "ad91dcf72540a8b2de32a7a1" -> { key ->

                when (key) {
                    "hu.gps.latitude", "hu.gps.longitude", "hu.gps.time", "hu.gps.age", "hu.gps.speed",
                    "hu.gps.heading", "hu.gps.accuracy", "hu.gps.altitude", "hu.gps.hasBearing",
                    "hu.gps.hasSpeed", "hu.gps.hasAccuracy", "hu.gps.hasAltitude" -> true
                    else -> false
                }
            }
            else -> null
        }
    }

    public fun matches(term: String): Boolean = term.isEmpty() || name.contains(term, true) ||
        scope.contains(term, true) || signature.contains(term, true) || id.contains(term, true) ||
        group.contains(term, true) || kind.contains(term, true) || provider.contains(term, true) ||
        source.contains(term, true) || operation.contains(term, true) || accessState.contains(term, true) ||
        trigger.contains(term, true) || requiredPermission.contains(term, true) ||
        updateMode.name.contains(term, true) || updateMode.label.contains(term) || callbackPrefixes.any { it.contains(term, true) } ||
        readingPrefixes.any { it.contains(term, true) }
}

public data class CatalogPage(val entries: List<CatalogEntry>, val nextOffset: Int?)


public class CatalogCursor internal constructor(
    private val term: String, private val accessState: String?, private val start: Int, private val end: Int
) : Closeable {
    public var position: Int = start
        private set
    private var lookahead: CatalogEntry? = null
    private var predicate: ((CatalogEntry) -> Boolean)? = null

    public fun selectAndroidReadPaths(accept: (CatalogEntry, AndroidReadPath) -> Boolean): CatalogCursor =
        select(setOf("Binder", "AndroidAPI")) { entry ->
            AndroidReadPaths.forEntry(entry)?.let { accept(entry, it) } == true
        }

    public fun select(kinds: Set<String>, scopes: Set<String> = emptySet(), accept: (CatalogEntry) -> Boolean): CatalogCursor = apply {
        check(position == start && predicate == null)
        require(kinds.isNotEmpty())
        predicate = { it.kind in kinds && (scopes.isEmpty() || it.scope in scopes) && accept(it) }
    }

    public fun nextPage(limit: Int = 40, cancelled: () -> Boolean = { false }): CatalogPage {
        require(limit in 1..200)
        if (cancelled() || Thread.currentThread().isInterrupted) throw CancellationException()
        val rows = ArrayList<CatalogEntry>(limit)
        lookahead?.let { rows.add(it) }
        lookahead = null
        while (position < end) {
            if (cancelled() || Thread.currentThread().isInterrupted) throw CancellationException()
            val entry = catalogAt(position++)
            if (accessState != null && entry.accessState != accessState) continue
            if (!entry.matches(term) || predicate?.invoke(entry) == false) continue
            if (rows.size == limit) {
                lookahead = entry
                return CatalogPage(rows, position - 1)
            }
            rows.add(entry)
        }
        return CatalogPage(rows, null)
    }

    override fun close() {
        position = end
        lookahead = null
        predicate = null
    }
}


private val catalogOffsetsById by lazy {
    buildMap {
        repeat(catalogGroups.sumOf { it.count }) { offset ->
            val id = catalogAt(offset).id
            check(put(id, offset) == null) { "Duplicate catalog ID: $id" }
        }
    }
}


public class InterfaceCatalog internal constructor(private val session: My16Ada?) {

    public constructor() : this(null)

    public companion object {

        public const val PUBLIC_ASSOCIATIONS: String = "公开 API 关联"


        public fun readLocalAndroidConnections(context: Context, caller: CatalogCaller, kind: AndroidConnectionKind,
            result: (AndroidConnectionDetails) -> Unit): Subscription =
            CatalogAudit(caller, "catalog.android.connection_details", "kind=" + kind.name).run({ true }) { trace ->
                readAndroidConnectionDetails(context, kind, trace, result)
            }
    }

    private fun entry(id: String): CatalogEntry? = catalogOffsetsById[id]?.let(::catalogAt)


    public fun capability(id: String): HeadUnitCapability? = entry(id)?.let { meta ->
        val section = meta.publicReadSection()
        HeadUnitCapability(meta, session, section, section != null || meta.hasPublicCapabilityReadings())
    }


    public fun requestReads(caller: CatalogCaller, ids: Iterable<String>): Boolean {
        val rejected = linkedMapOf<ReadGate, Int>()
        fun reject(reason: ReadGate) { rejected[reason] = (rejected[reason] ?: 0) + 1 }

        val selected = ids.asSequence().distinct().mapNotNull { id ->
            val item = entry(id)
            if (item == null) {
                reject(ReadGate.UNKNOWN_ENTRY)
                return@mapNotNull null
            }
            val section = item.publicReadSection()
            val permission = item.executionPermission(section)
            permission.readBlock?.let {
                reject(it)
                return@mapNotNull null
            }
            Triple(item, section, permission)
        }.toList()
        val requested = selected.mapNotNullTo(linkedSetOf()) { it.second }

        val stableIds = selected.take(8).joinToString(",") { it.first.id }
        val scope = if (requested.isEmpty()) "sections=none" else sectionScope(requested.toTypedArray())
        return CatalogAudit(caller, "catalog.read.entries", "$scope ids=$stableIds").run({ it }) { trace ->

            val grants = HashMap<String, CapabilityAccess>()
            val permitted = linkedSetOf<AndroidSection>()
            var refreshSu = false
            var binderAccepted = false
            for ([item, section, permission] in selected) {
                val binder = item.binderRequest()
                if (binder != null) {
                    if (session == null || !session.isRunning || session.locationAccessLost) {
                        reject(ReadGate.SESSION_INACTIVE)
                        continue
                    }
                    if (item.requiredPermission.isNotEmpty()) {
                        val access = grants.getOrPut(item.requiredPermission) {
                            session.catalogSystemAccess(item.requiredPermission)
                        }
                        if (access != CapabilityAccess.GRANTED) {
                            if (access != CapabilityAccess.DENIED) {
                                reject(ReadGate.SYSTEM_UNCONFIRMED)
                                continue
                            }
                            if (!session.suEnabled) {
                                reject(ReadGate.SYSTEM_DENIED)
                                continue
                            }
                        }
                    }
                    if (session.requestBinder(item, binder)) binderAccepted = true
                    else reject(ReadGate.SESSION_INACTIVE)
                    continue
                }
                if (permission == Permission.SU) {
                    if (session?.suEnabled != true) reject(ReadGate.SU_DISABLED) else refreshSu = true
                    continue
                }
                checkNotNull(section)
                if (permission == Permission.ALLOW) {
                    permitted.add(section)
                    continue
                }
                val live = grants.getOrPut(item.requiredPermission) {
                    session?.catalogSystemAccess(item.requiredPermission) ?: CapabilityAccess.UNKNOWN
                }
                when (live) {
                    CapabilityAccess.GRANTED -> permitted.add(section)
                    CapabilityAccess.DENIED, CapabilityAccess.UNDECLARED -> reject(ReadGate.SYSTEM_DENIED)
                    else -> reject(ReadGate.SYSTEM_UNCONFIRMED)
                }
            }
            for ([reason, count] in rejected) trace?.reportDetails(
                "catalog.read.permission", ReadTracePhase.NOT_SENT, 0L, reason.state,
                details = mapOf("entry_count" to count.toLong()), response = reason.note
            )
            val androidAccepted = permitted.isNotEmpty() && session?.refreshCatalogAndroid(permitted) == true
            val suAccepted = refreshSu && session?.requestTelemetryBefore(Long.MAX_VALUE, trace) != null
            androidAccepted || suAccepted || binderAccepted
        }
    }

    @Deprecated(
        "Specify a CatalogCaller",
        ReplaceWith("requestReads(CatalogCaller.SDK_CLIENT, ids)", "com.ohyooo.my16ada.sdk.CatalogCaller")
    )
    public fun requestReads(ids: Iterable<String>): Boolean = requestReads(CatalogCaller.LEGACY_UNKNOWN, ids)


    public fun refreshAndroid(caller: CatalogCaller, vararg sections: AndroidSection): Boolean =
        CatalogAudit(caller, "catalog.read.android", sectionScope(sections)).run({ it }) {
            session?.refreshCatalogAndroid(sections.toSet()) == true
        }


    public fun readAndroidBefore(caller: CatalogCaller, deadlineElapsedMillis: Long, observer: ReadTrace? = null,
        vararg sections: AndroidSection): Subscription? =
        CatalogAudit(caller, "catalog.read.android", sectionScope(sections), observer ?: ReadTraceBus.trace)
            .run({ it != null }) { session?.requestSystemBefore(deadlineElapsedMillis, sections, it) }

    public fun readTelemetryBefore(caller: CatalogCaller, deadlineElapsedMillis: Long,
        observer: ReadTrace? = null): Subscription? =
        CatalogAudit(caller, "catalog.read.linux", downstream = observer ?: ReadTraceBus.trace)
            .run({ it != null }) { session?.requestTelemetryBefore(deadlineElapsedMillis, it) }


    public fun readOnce(caller: CatalogCaller, measurement: CatalogMeasurement): Boolean =
        CatalogAudit(caller, "catalog.read.once", "operation=${measurement.operationId}").run({ it }) { trace ->
            session?.requestCatalogMeasurement(measurement, trace) == true
        }


    public fun refreshTelemetry(caller: CatalogCaller): Boolean =
        CatalogAudit(caller, "catalog.read.linux").run({ it }) { session?.refreshCatalogProvider("telemetry") == true }

    @IgnorableReturnValue
    public fun refreshSession(caller: CatalogCaller): Boolean =
        CatalogAudit(caller, "catalog.session.refresh").run({ it }) { session?.refreshCatalogSession() == true }

    internal fun refreshProvider(caller: CatalogCaller, id: String): Boolean =
        CatalogAudit(caller, "catalog.read.provider").run({ it }) { session?.refreshCatalogProvider(id) == true }

    @IgnorableReturnValue
    public fun startSession(caller: CatalogCaller): Boolean =
        CatalogAudit(caller, "catalog.session.start").run({ it }) { session?.startCatalogSession() == true }

    @IgnorableReturnValue
    public fun stopSession(caller: CatalogCaller): Boolean =
        CatalogAudit(caller, "catalog.session.stop").run({ it }) { session?.stopCatalogSession() == true }


    public fun observe(caller: CatalogCaller, listener: ReadingObserver): Subscription =
        observe(caller, changesOnly = false, includeSnapshot = true, listener)

    public fun observeChanges(caller: CatalogCaller, includeSnapshot: Boolean, listener: ReadingObserver): Subscription =
        observe(caller, changesOnly = true, includeSnapshot, listener)

    internal fun observe(caller: CatalogCaller, changesOnly: Boolean, includeSnapshot: Boolean,
        listener: ReadingObserver): Subscription =
        CatalogAudit(caller, "catalog.session.observe").run({ true }) {
            val handle = checkNotNull(session).observeCatalog(changesOnly, includeSnapshot, listener)
            object : Subscription {
                private var cancelled = false
                override fun cancel() {
                    handle.cancel()
                    if (cancelled) return
                    cancelled = true
                    CatalogAudit(caller, "catalog.session.unobserve").run({ true }) { }
                }
            }
        }

    public fun permissions(caller: CatalogCaller): List<PermissionStatus> =
        CatalogAudit(caller, "catalog.app.permissions").run({ session != null }) {
            session?.catalogPermissions().orEmpty()
        }


    public fun readLastLocationDetails(caller: CatalogCaller, result: (LastLocationDetails) -> Unit): Subscription? =
        CatalogAudit(caller, "catalog.location.last_cached").run({ it != null }) { trace ->
            session?.readCatalogLocationDetails(trace, result)
        }


    public fun cameraConnections(caller: CatalogCaller): Map<My16Ada.Camera, My16Ada.CameraConnection> =
        CatalogAudit(caller, "catalog.camera.connections").run({ it.isNotEmpty() }) {
            val sdk = session?.takeIf { it.isRunning }
            if (sdk == null) emptyMap() else My16Ada.Camera.entries.associateWith(sdk::cameraConnection)
        }


    public fun observeTurnSignal(caller: CatalogCaller, result: (My16Ada.TurnSignal?) -> Unit): Subscription? =
        CatalogAudit(caller, "catalog.camera.observe_turn").run({ it != null }) {
            session?.takeIf { it.isRunning }?.observeTurnSignal(result)
        }

    public fun checkCameraPreview(caller: CatalogCaller, camera: My16Ada.Camera, result: (Boolean) -> Unit): Unit =
        checkCamera(caller, camera, result) { sdk -> sdk.checkCameraPreview(camera, result) }

    public fun checkTurnPreview(caller: CatalogCaller, result: (Boolean) -> Unit): Unit =
        checkCamera(caller, My16Ada.Camera.REAR_WIDE, result) { sdk -> sdk.checkTurnPreview(result) }

    private fun checkCamera(caller: CatalogCaller, camera: My16Ada.Camera, result: (Boolean) -> Unit,
        check: (My16Ada) -> Unit) {
        val sdk = session?.takeIf { it.isRunning }
        CatalogAudit(caller, "catalog.camera.preflight", camera.name).run({ sdk != null }) {
            if (sdk == null) result(false) else check(sdk)
        }
    }


    public fun previewCamera(caller: CatalogCaller, camera: My16Ada.Camera, target: SurfaceView,
        onReleased: () -> Unit, onState: (My16Ada.PreviewState) -> Unit): Subscription? =
        previewCamera(caller, camera, target, false, onReleased, onState)

    public fun previewCamera(caller: CatalogCaller, camera: My16Ada.Camera, target: SurfaceView, power: Boolean,
        onReleased: () -> Unit, onState: (My16Ada.PreviewState) -> Unit): Subscription? =
        CatalogAudit(caller, "catalog.camera.preview", "${camera.name} power=$power").run({ it != null }) {
            session?.previewCamera(camera, target, power, onReleased, onState)
        }

    public fun requestRearView(caller: CatalogCaller, owner: Subscription, view: My16Ada.RearView,
        onAccepted: (Boolean) -> Unit) {
        val sdk = session ?: return onAccepted(false)
        CatalogAudit(caller, "catalog.camera.rear_view", view.name).run({ true }) {
            sdk.requestRearView(owner, view, onAccepted)
        }
    }


    public fun previewTurnCamera(caller: CatalogCaller, target: SurfaceView, onReleased: () -> Unit,
        onState: (My16Ada.PreviewState) -> Unit): Subscription? =
        CatalogAudit(caller, "catalog.camera.preview_turn").run({ it != null }) {
            session?.previewTurnCamera(target, onReleased, onState)
        }


    public fun readAudio(caller: CatalogCaller, read: ContextAudioRead, callback: (AudioResult) -> Unit): Boolean =
        CatalogAudit(caller, "catalog.audio.read", read.name).run({ it }) {
            val controller = session?.catalogAudioController() ?: return@run false
            when (read) {
                ContextAudioRead.STATUS -> controller.refresh(callback)
                ContextAudioRead.PRESETS -> controller.refreshPresets(callback)
                ContextAudioRead.STATIONS -> controller.refreshStations(callback)
            }
        }


    public fun executeAudio(caller: CatalogCaller, command: AudioCommand, callback: (AudioResult) -> Unit): Boolean =
        CatalogAudit(caller, "catalog.audio.request", command.name).run({ it }) {
            command.directRequest && session?.catalogAudioController()?.execute(command, callback) == true
        }


    public fun audioObservationInvalidated(): Boolean =
        session?.existingCatalogAudioController()?.observationInvalidated() != false

    public fun cancelAudio(caller: CatalogCaller): Unit =
        CatalogAudit(caller, "catalog.audio.cancel").run({ true }) {
            val controller = session?.existingCatalogAudioController() ?: return@run
            controller.cancelPending()
        }


    public fun audioFacts(caller: CatalogCaller, sinceElapsedMillis: Long): CatalogAudioFacts? =
        CatalogAudit(caller, "catalog.audio.observed_facts").run({ it != null }) {
            val sdk = session?.takeIf { it.isRunning } ?: return@run null
            CatalogAudioFacts(AudioPowerReport.from(sdk), AudioHardware.from(sdk), BluetoothAudioFeatures.from(sdk),
                DiscInsertion.from(sdk), SoundSettings.from(sdk), SoundSettings.speedVolumeSetting(sdk),
                SoundSettings.loudnessCode(sdk), sdk.existingCatalogAudioController()?.soundChanges(sinceElapsedMillis))
        }

    private fun sectionScope(sections: Array<out AndroidSection>): String =
        if (sections.isEmpty()) "sections=all" else sections.distinct().joinToString(",", "sections=") { it.key }

    public fun groups(): List<CatalogGroup> = catalogGroups.toList()
    public fun accessStates(): List<String> = interfaceStates + listOf("DECLARED_ONLY", "COVERED_BY_PUBLIC_API")

    public fun cursor(query: String = "", group: String? = null, offset: Int = 0, accessState: String? = null): CatalogCursor {
        require(offset >= 0)
        val range = group?.let { key -> catalogGroups.first { it.group == key } }
        val end = range ?: catalogGroups.last()
        return CatalogCursor(query.trim(), accessState, maxOf(offset, range?.offset ?: 0), end.offset + end.count)
    }

    public fun page(query: String = "", group: String? = null, offset: Int = 0, limit: Int = 40,
             accessState: String? = null, cancelled: () -> Boolean = { false }): CatalogPage =
        cursor(query, group, offset, accessState).use { it.nextPage(limit, cancelled) }

    public fun forEach(cancelled: () -> Boolean = { false }, visit: (CatalogEntry) -> Unit): Int {
        val count = catalogGroups.sumOf { it.count }
        repeat(count) {
            if (cancelled() || Thread.currentThread().isInterrupted) throw CancellationException()
            visit(catalogAt(it))
        }
        return count
    }
}
