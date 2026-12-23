
package com.ohyooo.my16ada.sdk

import com.ohyooo.my16ada.sdk.headunit.AndroidSection
import com.ohyooo.my16ada.sdk.telemetry.CPU_ONLINE_PATH


public enum class Permission {

    ALLOW,


    DENIED,


    SU,

    SYSTEM;

    internal val readBlock: ReadGate?
        get() = when (this) {
            ALLOW, SYSTEM, SU -> null
            DENIED -> ReadGate.NOT_IMPLEMENT
        }
}


public enum class CapabilityAccess { NOT_REQUIRED, GRANTED, DENIED, UNDECLARED, UNKNOWN }


public class HeadUnitCapability internal constructor(
    public val meta: CatalogEntry,
    private val session: My16Ada?,
    private val section: AndroidSection?,
    public val hasPublicReadings: Boolean
) {

    public val description: String? get() = when {
        meta.kind == "Binder" && hasPublicReadings -> "按当前应用权限读取固定原厂接口，缺少权限时仅在已启用 Root 后使用 Broker"
        permission == Permission.SU -> "使用系统 su 读取指定统计文件并刷新系统统计"
        section != null -> "刷新公开 Android ${section.key} 分区；只展示匹配本条目的读数"
        hasPublicReadings && meta.kind == "LinuxRead" -> "展示当前会话已有的标准 Linux 统计"
        hasPublicReadings -> "展示当前会话已有的公开 Android 读数"
        else -> null
    }

    public val permission: Permission = meta.executionPermission(section)
    public val updateMode: UpdateMode get() = meta.updateMode
    public val callbackPrefixes: List<String> get() = meta.callbackPrefixes


    public val requirement: String? get() = meta.requiredPermission.takeIf { it.isNotBlank() }


    public fun access(permissions: Map<String, PermissionState> = emptyMap()): CapabilityAccess {
        val name = requirement ?: return if (permission == Permission.ALLOW) CapabilityAccess.NOT_REQUIRED else CapabilityAccess.UNKNOWN
        return when (permissions[name]) {
            PermissionState.GRANTED -> CapabilityAccess.GRANTED
            PermissionState.DENIED -> CapabilityAccess.DENIED
            PermissionState.UNDECLARED -> CapabilityAccess.UNDECLARED
            null -> CapabilityAccess.UNKNOWN
        }
    }


    public fun latest(): List<Reading> =
        if (hasPublicReadings) session?.publicCapabilityReadings(meta).orEmpty() else emptyList()


    public fun requestRead(caller: CatalogCaller): Boolean =
        session?.catalog?.requestReads(caller, listOf(meta.id)) == true

    @Deprecated("Specify a CatalogCaller")
    public val requestRead: (() -> Boolean)? =
        if (session != null && permission.readBlock == null && hasPublicReadings)
            ({ requestRead(CatalogCaller.LEGACY_UNKNOWN) }) else null
}

private val activeAndroidSections = setOf(AndroidSection.RUNTIME, AndroidSection.RAM, AndroidSection.STORAGE, AndroidSection.UI)
private val publicAndroidStatusIds = setOf("hu.wifi.enabled", "hu.bt.enabled")


private val standardLinuxPaths = mapOf(
    CPU_ONLINE_PATH to Permission.SU,
    "/proc/stat" to Permission.SU,
    "/proc/meminfo" to Permission.SU,
    "/proc/loadavg" to Permission.SU,
    "/proc/vmstat" to Permission.SU,
    "/proc/diskstats" to Permission.SU
)

internal fun usesSu(path: String): Boolean = standardLinuxPaths[path] == Permission.SU


public val Reading.requiresSuTelemetry: Boolean
    get() = id.startsWith("linux.") && usesSu(source)


internal fun CatalogEntry.publicReadSection(): AndroidSection? {
    if (kind != "AndroidAPI" || provider != "headunit" || operation != "QUERY" ||
        trigger != "start_or_manual_refresh" || requiredPermission.isNotBlank() || !hasDirectReadings()) return null
    val section = readingPrefixes.firstOrNull()?.let(AndroidSection::forPrefix)
    return section?.takeIf { it in activeAndroidSections && readingPrefixes.all { key -> AndroidSection.forPrefix(key) == it } }
}

private val binderChannels = SystemRequest.entries.mapNotNull { request ->
    request.channel?.let { it to request }
}.toMap()

internal fun CatalogEntry.binderRequest(): SystemRequest? {
    if (kind != "Binder" || operation != "QUERY" || !hasDirectReadings()) return null
    val request = binderChannels[readingPrefixes.singleOrNull() ?: return null] ?: return null
    return request.takeIf { signature.substringBefore(' ') == it.code.toString() &&
        requiredPermission == it.permission.orEmpty() }
}


internal fun CatalogEntry.executionPermission(section: AndroidSection?): Permission = when {
    kind == "LinuxRead" && hasPublicCapabilityReadings() && usesSu(signature) -> Permission.SU
    binderRequest() != null -> if (requiredPermission.isBlank()) Permission.ALLOW else Permission.SYSTEM
    section == null -> Permission.DENIED
    requiredPermission.isBlank() -> Permission.ALLOW
    else -> Permission.SYSTEM
}

internal fun CatalogEntry.hasPublicCapabilityReadings(): Boolean {
    if (operation != "QUERY" || !hasDirectReadings()) return false
    return when (kind) {
        "Binder" -> binderRequest() != null
        "LinuxRead" -> provider == "telemetry" && signature in standardLinuxPaths
        "AndroidAPI" -> provider == "headunit" && readingPrefixes.singleOrNull() in publicAndroidStatusIds
        else -> false
    }
}
