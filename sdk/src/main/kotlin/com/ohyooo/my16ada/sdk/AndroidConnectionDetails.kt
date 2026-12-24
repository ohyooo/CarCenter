package com.ohyooo.my16ada.sdk

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkInfo
import android.net.wifi.SupplicantState
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import java.net.Inet6Address
import java.net.NetworkInterface
import java.net.SocketException
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

public enum class AndroidConnectionKind { WIFI, BLUETOOTH }


public class AndroidConnectionDetails internal constructor(
    public val state: DataState,
    public val sections: List<AndroidConnectionSection> = emptyList(),
)

public class AndroidConnectionSection internal constructor(
    public val label: String,
    public val rows: List<AndroidConnectionField>,
)

public class AndroidConnectionField internal constructor(public val label: String, public val value: String)

internal fun readAndroidConnectionDetails(
    context: Context,
    kind: AndroidConnectionKind,
    trace: ReadTrace?,
    result: (AndroidConnectionDetails) -> Unit,
): Subscription {
    val app = context.applicationContext ?: context
    val permission = when (kind) {
        AndroidConnectionKind.WIFI -> Manifest.permission.ACCESS_WIFI_STATE
        AndroidConnectionKind.BLUETOOTH -> Manifest.permission.BLUETOOTH
    }
    val job = CoroutineScope(Dispatchers.Main).launch {
        val read = withContext(Dispatchers.IO) {
            try {
                if (!app.grants(permission)) AndroidConnectionDetails(DataState.DENIED)
                else {
                    val details = when (kind) {
                        AndroidConnectionKind.WIFI -> wifiDetails(app)
                        AndroidConnectionKind.BLUETOOTH -> bluetoothDetails()
                    }
                    if (app.grants(permission)) details else AndroidConnectionDetails(DataState.DENIED)
                }
            } catch (_: SecurityException) {
                AndroidConnectionDetails(DataState.DENIED)
            } catch (_: RuntimeException) {
                AndroidConnectionDetails(DataState.ERROR)
            }
        }

        trace?.report("catalog.android.connection_details", ReadTracePhase.OBSERVED, 0L, read.state)
        result(read)
    }
    return object : Subscription {
        override fun cancel() { job.cancel() }
    }
}

private fun Context.grants(permission: String) =
    AppPermissions.check(this, permission, trace = null) == PackageManager.PERMISSION_GRANTED

private data class WifiIdentity(
    val networkId: Int, val ssid: String?, val bssid: String?, val stationMac: String?, val ipv4: Int,
)

private data class WifiLink(val state: NetworkInfo.State, val ssid: String?)

@Suppress("DEPRECATION")
private fun WifiInfo.association(radio: Int): WifiIdentity? =
    if (radio != WifiManager.WIFI_STATE_ENABLED || supplicantState != SupplicantState.COMPLETED || networkId < 0) null
    else WifiIdentity(networkId, wifiName(ssid), mac(bssid), mac(macAddress), ipAddress)

@Suppress("DEPRECATION")
private fun wifiDetails(app: Context): AndroidConnectionDetails {
    val wifi = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        ?: return AndroidConnectionDetails(DataState.UNSUPPORTED)
    val networkPermission = app.grants(Manifest.permission.ACCESS_NETWORK_STATE)
    val connectivity = if (networkPermission) app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        else null
    fun link() = connectivity?.getNetworkInfo(ConnectivityManager.TYPE_WIFI)
        ?.let { WifiLink(it.state, wifiName(it.extraInfo)) }

    val beforeRadio = wifi.wifiState
    val beforeLink = link()
    val joined = wifi.connectionInfo?.association(beforeRadio)

    val connectedSsid = beforeLink?.takeIf { it.state == NetworkInfo.State.CONNECTED }?.ssid
    val linkCandidate = joined?.takeIf { it.bssid != null && connectedSsid != null && it.ssid == connectedSsid }
    val ipCandidate = linkCandidate?.ipv4?.takeIf { it != 0 }
    val dhcp = ipCandidate?.let { current -> wifi.dhcpInfo?.takeIf { it.ipAddress == current } }
    val ipv6 = linkCandidate?.let { ipv6OnWifiInterface(ipCandidate, it.stationMac) }

    val afterLink = link()
    val radio = wifi.wifiState
    val recent = wifi.connectionInfo
    val after = recent?.association(radio)
    val changed = beforeRadio != radio || joined != after || beforeLink != afterLink
    val confirmed = after.takeUnless { changed }
    val verifiedLink = linkCandidate != null && confirmed == linkCandidate
    val linkState = afterLink?.state?.takeUnless { changed }
    val current = AndroidConnectionSection("当前 Wi-Fi", buildList {
        add(field("Wi-Fi 开关", when (radio) {
            WifiManager.WIFI_STATE_ENABLED -> "已开启"
            WifiManager.WIFI_STATE_ENABLING -> "开启中"
            WifiManager.WIFI_STATE_DISABLED -> "已关闭"
            WifiManager.WIFI_STATE_DISABLING -> "关闭中"
            else -> "状态未确认"
        }))
        add(field("连接状态", when {
            changed -> "读取期间连接发生变化，请返回后重新打开详情"
            verifiedLink -> "已连接，不代表互联网可用"
            confirmed != null -> "已完成 Wi-Fi 认证，IP 链路状态未确认"
            radio == WifiManager.WIFI_STATE_DISABLED || linkState == NetworkInfo.State.DISCONNECTED -> "未连接"
            linkState == NetworkInfo.State.CONNECTING -> "连接中"
            else -> "未确认当前连接"
        }))
        if (!networkPermission) add(field("系统网络状态", "Android 未授予网络状态读取权限"))
        add(field("本机 Wi-Fi MAC", mac(recent?.macAddress) ?: NOT_REPORTED))
        if (confirmed != null && recent != null) {
            add(field("网络名称（SSID）", confirmed.ssid ?: NOT_REPORTED))
            add(field("接入点 MAC（BSSID）", confirmed.bssid ?: NOT_REPORTED))
            if (verifiedLink) {
                add(field("IPv4 地址", ipv4Text(ipCandidate) ?: NOT_REPORTED))
                add(field("IPv4 网关（DHCP）", ipv4Text(dhcp?.gateway) ?: NOT_REPORTED))
                add(field("IPv4 DNS（DHCP）", listOfNotNull(ipv4Text(dhcp?.dns1), ipv4Text(dhcp?.dns2))
                    .distinct().joinToString("、").ifEmpty { NOT_REPORTED }))
                add(field("IPv6 地址", ipv6?.joinToString("\n")?.ifEmpty { "该接口未报告 IPv6 地址" }
                    ?: "无法核对同一个 Wi-Fi 接口"))
                add(field("IPv6 网关／DNS", "Android 4.2 公开接口无法可靠读取"))
            } else add(field("IP 链路详情", "未能核对同一 Wi-Fi 连接，未合并地址或 DHCP 数据"))
            recent.rssi.takeIf { it in -126..0 }?.let { add(field("信号强度", "$it dBm")) }
            recent.linkSpeed.takeIf { it > 0 }?.let { add(field("链路速度", "$it Mbps")) }
        }
    })

    val remembered = try {
        wifi.configuredNetworks?.map { config ->
            val name = wifiName(config.SSID)
            val pinnedBssid = mac(config.BSSID)
            val state = when {
                confirmed != null && config.networkId == confirmed.networkId && name != null && name == confirmed.ssid &&
                    (pinnedBssid == null || pinnedBssid == confirmed.bssid) ->
                    if (verifiedLink) "本次已连接" else "本次已认证"
                config.status == WifiConfiguration.Status.DISABLED -> "配置已停用"
                else -> "已保存"
            }
            field(name ?: "系统未提供网络名称", state + "\nBSSID：" + (pinnedBssid ?: "未固定或未报告"))
        }?.sortedBy { it.label }.orEmpty()
            .ifEmpty { listOf(field("列表无可见条目", "系统未返回可用配置，不代表没有保存的网络")) }
    } catch (_: SecurityException) {
        listOf(field("访问被拒", "平台未允许读取已保存 Wi-Fi 列表"))
    }
    return AndroidConnectionDetails(DataState.CACHED,
        listOf(current, AndroidConnectionSection("已保存的 Wi-Fi", remembered)))
}

@Suppress("DEPRECATION")
private fun bluetoothDetails(): AndroidConnectionDetails {
    val adapter = BluetoothAdapter.getDefaultAdapter() ?: return AndroidConnectionDetails(DataState.UNSUPPORTED)
    val radio = adapter.state
    val ready = radio == BluetoothAdapter.STATE_ON && adapter.isEnabled
    val current = AndroidConnectionSection("当前 Android 蓝牙", listOf(
        field("蓝牙开关", when (radio) {
            BluetoothAdapter.STATE_ON -> if (ready) "已开启" else "状态未确认"
            BluetoothAdapter.STATE_OFF -> if (FirmwareCompatibility.vendorSupported) "已关闭或服务尚未确认" else "已关闭"
            BluetoothAdapter.STATE_TURNING_ON -> "开启中"
            BluetoothAdapter.STATE_TURNING_OFF -> "关闭中"
            else -> "状态未确认"
        }),
        field("本机蓝牙名称", adapter.name?.takeIf { it.isNotBlank() } ?: NOT_REPORTED),
        field("本机蓝牙 MAC", mac(adapter.address) ?: NOT_REPORTED),
        field("A2DP 媒体", profileState(if (ready) adapter.getProfileConnectionState(BluetoothProfile.A2DP) else null)),
        field("HFP／耳机", profileState(if (ready) adapter.getProfileConnectionState(BluetoothProfile.HEADSET) else null)),
        field("当前连接的设备", "此处仅报告协议状态，不用已配对列表推断当前设备"),
    ))
    val remembered = if (!ready) listOf(field("蓝牙未就绪", "未读取已配对列表"))
    else try {
        adapter.bondedDevices.orEmpty().map { device ->
            field(device.name?.takeIf { it.isNotBlank() } ?: "系统未提供设备名称",
                "MAC：" + (mac(device.address) ?: NOT_REPORTED))
        }.sortedBy { it.label }.ifEmpty {
            listOf(field("列表无可见条目", "系统未返回已配对设备，也可能是服务尚未就绪"))
        }
    } catch (_: SecurityException) {
        listOf(field("访问被拒", "平台未允许读取已配对设备列表"))
    }
    return AndroidConnectionDetails(DataState.CACHED,
        listOf(current, AndroidConnectionSection("已配对设备（不代表已连接）", remembered)))
}

private fun profileState(state: Int?): String = when (state) {
    BluetoothProfile.STATE_CONNECTED -> "已连接（此协议）"
    BluetoothProfile.STATE_CONNECTING -> "连接中"
    BluetoothProfile.STATE_DISCONNECTING -> "断开中"
    BluetoothProfile.STATE_DISCONNECTED ->
        if (FirmwareCompatibility.vendorSupported) "未报告连接，服务状态未确认" else "未连接"
    else -> "未取得状态"
}

private fun ipv6OnWifiInterface(ipv4: Int?, stationMac: String?): List<String>? {
    if (stationMac == null) return null
    return try {
        val macBytes = stationMac.split(':').map { it.toInt(16).toByte() }.toByteArray()

        val interfaces = NetworkInterface.getNetworkInterfaces()?.let(Collections::list).orEmpty()
        val link = interfaces.singleOrNull { it.hardwareAddress?.contentEquals(macBytes) == true } ?: return null
        val addresses = Collections.list(link.inetAddresses)
        if (ipv4 != null && addresses.none { it.address.contentEquals(ipv4Bytes(ipv4)) }) return null
        addresses.filterIsInstance<Inet6Address>()
            .filterNot { it.isAnyLocalAddress || it.isMulticastAddress || it.isLoopbackAddress }
            .mapNotNull { it.hostAddress }.distinct()
    } catch (_: SocketException) { null }
}


private fun ipv4Bytes(ip: Int): ByteArray = ByteArray(4) { (ip ushr (8 * it)).toByte() }
private fun ipv4Text(ip: Int?): String? = ip?.takeIf { it != 0 }?.let {
    ipv4Bytes(it).joinToString(".") { octet -> (octet.toInt() and 0xff).toString() }
}

private const val NOT_REPORTED = "系统未报告"
private val macPattern = Regex("(?:[0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}")

private val maskedMacs = setOf("02:00:00:00:00:00", "00:00:00:00:00:00", "FF:FF:FF:FF:FF:FF")
private fun mac(address: String?): String? =
    address?.takeIf(macPattern::matches)?.uppercase()?.takeUnless(maskedMacs::contains)
private fun wifiName(name: String?): String? =
    name?.removeSurrounding("\"")?.takeUnless { it.isBlank() || it == "<unknown ssid>" || it == "0x" }
private fun field(label: String, value: String): AndroidConnectionField = AndroidConnectionField(label, value)
