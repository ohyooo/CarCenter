
package com.ohyooo.my16ada.sdk

import com.ohyooo.my16ada.sdk.headunit.AndroidSection
import java.util.Collections


public data class AndroidReadPath internal constructor(
    val publicApi: String,
    val readingPrefixes: List<String>,
    val requiredPermission: String
) {

    public val passiveOnly: Boolean get() = when (readingPrefixes.singleOrNull()) {
        "hu.bt.connectionNotice", "hu.systemEvents.display", "hu.systemEvents.input" -> true
        else -> false
    }


    public val statusIds: List<String> by lazy { AndroidSection.statusIdsFor(readingPrefixes) }
}


public object AndroidReadPaths {

    private const val CURRENT_ACCESSORY = "3e167ae8ac9e821e51c79b0e"
    private const val BLUETOOTH = "android.permission.BLUETOOTH"
    private const val NETWORK = "android.permission.ACCESS_NETWORK_STATE"
    private const val WIFI = "android.permission.ACCESS_WIFI_STATE"
    private const val GPS = "android.permission.ACCESS_FINE_LOCATION"


    private fun ownPermissionKeys(kind: String) = listOf(GPS, BLUETOOTH, WIFI, NETWORK)
        .joinToString(" ") { "application.$kind.$it" }

    private fun via(api: String, keys: String, permission: String = "") = AndroidReadPath(
        api, Collections.unmodifiableList(keys.split(' ').map { "hu.$it" }), permission
    )

    public fun forEntry(entry: CatalogEntry): AndroidReadPath? = when {
        entry.kind == "Binder" && entry.accessState == "DECLARED_ONLY" -> binder(entry.id)
        else -> null
    }


    public fun exactReadingId(entry: CatalogEntry): String? = "hu.usb.accessory".takeIf {
        entry.id == CURRENT_ACCESSORY && entry.kind == "Binder" && entry.accessState == "DECLARED_ONLY" &&
            entry.scope == "android.hardware.usb.IUsbManager" && entry.name == "getCurrentAccessory" &&
            entry.signature == "3 ()Landroid/hardware/usb/UsbAccessory;"
    }



    private fun binder(id: String): AndroidReadPath? {
        return when (id) {

            "25ee8228d7f5b21cb2fc01b9" -> via("AudioManager.getStreamVolume（主音量模式下为统一值）", "audio.volume")
            "9b4f95c3762780666e7f65f1" -> via("AudioManager.getStreamMaxVolume（主音量模式下为统一上限）", "audio.max")
            "2900ce9e35d0c192ae7fd87e" -> via("AudioManager.getRingerMode", "audio.ringer")
            "74277b67b041e7e1d006b40f" -> via("AudioManager.getMode", "audio.mode")
            "d952c3f15bfb1771e8b41c8d" -> via("AudioManager.isSpeakerphoneOn", "audio.speaker")
            "a1decf21e550293446787513" -> via("AudioManager.isBluetoothScoOn", "audio.sco")


            "51a6384248d9e596f7660cec" -> via("AudioManager.getVibrateSetting", "audioPolicy.0.setting audioPolicy.1.setting")
            "48853771cf644f8385123d7a" -> via("AudioManager.shouldVibrate", "audioPolicy.0.allowed audioPolicy.1.allowed")


            "01f72335f8b9d75a76730e38",
            "79bd6a41094dfa6ab1c1fb7c" -> via("BluetoothAdapter.isEnabled", "bt.enabled", BLUETOOTH)
            "c09715a45873b3ff9d4b455c",
            "4322d67f12fcd27592acbe77" -> via("BluetoothAdapter.getName（仅 SDK 显式允许显示名称）", "bt.name", BLUETOOTH)

            "74f188d5f3f000429bca54b4" -> via("BluetoothAdapter.getState", "bt.state", BLUETOOTH)
            "51dab226e6bbf46e9d67e5ef" -> via("BluetoothAdapter.getScanMode", "bt.scan", BLUETOOTH)
            "19ab35b664362af6dd71196f" -> via("BluetoothAdapter.isDiscovering", "bt.discovery", BLUETOOTH)


            "78daa5d82516d921118dbc5a" -> via("BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED（仅总连接变化通知缓存，非当前查询）",
                "bt.connectionNotice", BLUETOOTH)
            "3801ae6a7b8886247519fdcd" -> via("BluetoothAdapter.getProfileConnectionState", "bt.profile.1 bt.profile.2", BLUETOOTH)
            "7ae69fbf90c9a60fa9231698" -> via("BluetoothAdapter.getBondedDevices（仅最近一次非空配对数量，不展示设备）", "bt.paired", BLUETOOTH)
            "2ca0f08aa6e0ebabde9412de" -> via("BluetoothDevice.getBondState", "bt.device", BLUETOOTH)
            "8d20cc789f54936e053ed40d" -> via("BluetoothDevice.getName（仅 SDK 显式允许显示名称）", "bt.device", BLUETOOTH)
            "8b15a6fc9ebb891ea0ce4732" -> via("BluetoothDevice.getBluetoothClass", "bt.device", BLUETOOTH)
            "b849cb19fdde3bf712a8ed1b" -> via("BluetoothDevice.getUuids", "bt.device", BLUETOOTH)


            "ecd82ec5a8d2093132a2162b" -> via("ConnectivityManager.getActiveNetworkInfo",
                "network.available network.type network.state network.detail network.connected network.subtype network.roaming network.transportAvailable", NETWORK)
            "9e0ae7750c8402a3ef747684" -> via("ConnectivityManager.getAllNetworkInfo（仅条目数，不含单项回退）", "networks.count", NETWORK)
            "ac0e769f54b1ad3deaa66373" -> via("ConnectivityManager.getNetworkInfo（仅批量读取失败时）",
                "networks.fallback", NETWORK)
            "f5c56598e7c1019120bd1050" -> via("ConnectivityManager.isActiveNetworkMetered", "network.metered", NETWORK)
            "0a5379713d180ac95a3f757f" -> via("ConnectivityManager.getNetworkPreference", "network.preference", NETWORK)
            "ad3bc6004b00fe46ad7331a2" -> via("WifiManager.getConnectionInfo（仅已有的信号强度和链路速度）",
                "wifi.rssi wifi.speed", WIFI)
            "afba45ddc66e6273296d21d4" -> via("WifiManager.getWifiState", "wifi.status wifi.enabled", WIFI)
            "a6d7255ea2e20297b9305899" -> via("WifiManager.getDhcpInfo", "wifi.leaseSeconds wifi.leaseUnlimited", WIFI)


            "255b7177bcfcc77f9e24c17f" -> via("LocationManager.getBestProvider（仅固定条件下是否首选 GPS，不是位置）", "gps.preferred", GPS)
            "ca6dda64f06ed7455987d959" -> via("LocationManager.getLastKnownLocation(GPS_PROVIDER)（需开启位置详情）",
                "gps.latitude gps.longitude gps.time gps.age gps.speed gps.heading gps.accuracy gps.altitude " +
                    "gps.hasSpeed gps.hasBearing gps.hasAccuracy gps.hasAltitude", GPS)
            "051cb777bfd7e4dcdfddbef4" -> via("LocationManager.getAllProviders", "gps.provider", GPS)
            "08830b1cdfc42de2cf452875" -> via("LocationManager.getProviders(true)", "gps.enabledCount", GPS)
            "aead0a3e0bd1d6f70bd9bc7b" -> via("LocationManager.getProvider(GPS_PROVIDER)（仅提供方能力，不是定位数据）",
                "gps.capability.accuracy gps.capability.power gps.capability.satellite gps.capability.network " +
                "gps.capability.cell gps.capability.cost gps.capability.speed gps.capability.bearing gps.capability.altitude", GPS)
            "ab40d100dea4e56426e19437" -> via("LocationManager.isProviderEnabled(GPS_PROVIDER)", "gps.enabled", GPS)


            CURRENT_ACCESSORY -> AndroidReadPath("UsbManager.getAccessoryList（仅已有附件数量）", emptyList(), "")
            "98fa9332c459e61cc09a99b5" -> via("UsbManager.getDeviceList（仅已有的主机设备数）", "usb.count")
            "16f1a11a7474c7f9f2eea1d9" -> via("Environment.getExternalStorageState", "storage.external")


            "60fa9166386580a80280c70c" -> via("UiModeManager.getCurrentModeType", "ui.mode")
            "8c83b3a1deb035448f15cedd" -> via("UiModeManager.getNightMode", "ui.nightMode")
            "25a6d0fb1c79a511618d0fbb" -> via("PackageManager.getSystemAvailableFeatures", "features")
            "54f301569bf3e2131fbb57bf" -> via("PackageManager.hasSystemFeature", "platform.feature")
            "2f0eec9dc720618cbb137bcd" -> via("PackageManager.getSystemSharedLibraryNames", "platform.libraries platform.libraryCount")
            "a448268d4d01fd0f521b20bc" -> via("PackageManager.isSafeMode", "platform.safeMode")

            "fe7f7c6469a02851335d6dd8" -> via("PackageManager.getApplicationInfo(self, 0)", "application.enabled application.targetApi")
            "8b1afb6f24678da5c425e0cc" -> via("PackageManager.getApplicationEnabledSetting(self)", "application.enabledSetting")
            "17a7bf76047117c81ea40bbc" -> via("PackageManager.getLaunchIntentForPackage(self)（仅解析入口）", "application.launchResolved")
            "1fc69f5bc11adc5a4d3e8096" -> via("PackageManager.getActivityInfo(self entry, 0)", "application.entryOrientation application.entryLaunchMode")
            "3bb6426514f069718a24d0e4" -> via("PackageManager.getComponentEnabledSetting(self entry)", "application.entryEnabledSetting")
            "f77d0f27744a16aa7112f103" -> via("PackageManager.getPackageInfo(self, GET_PERMISSIONS)", ownPermissionKeys("declared"))
            "e273bcab5748778c0e404d73" -> via("PackageManager.getPermissionInfo", ownPermissionKeys("protection"))
            "4f66a8f2c36de8be288c5f8a" -> via("KeyCharacterMap.deviceHasKeys", "mediaKeys")

            "38ae121d96afa08451885931" -> via("DisplayManager.DisplayListener（最近变更类别，不含设备编号）", "systemEvents.display")
            "b9ce56cdcad28ff57495dd71" -> via("InputManager.InputDeviceListener（最近清单变化类别，不含设备编号）", "systemEvents.input")
            "972d2c76c90a6aff32f75e20" -> via("Display.getRealMetrics（系统报告的主屏宽高与逻辑 DPI；非面板实测，区别于应用资源密度）",
                "displays.0.width displays.0.height displays.0.density")
            "7dd7b44b306b137a831c4236" -> via("DisplayManager.getDisplays（仅返回条目数；只列主屏时不能排除系统回退，不含编号）", "displays.count")

            "870d42860f2bc6e5e2b8b244" -> via("Display.getRotation（仅主屏、已换算成角度）", "displays.0.rotation")
            "3f1bdc893633042679ae7b21" -> via("InputManager.getInputDevice（仅已上报的匿名来源大类）", "input.sourceClasses")
            "6d4a905db800385fd4fc666c" -> via("InputManager.getInputDeviceIds（仅数量，不含编号）", "input.count")
            "b2041a4d3f3d379eff7dea78" -> via("PowerManager.isScreenOn（肯定读数；熄屏以本会话系统通知为准）", "power.screen")
            "b1980d4268b3896e0d1a1fdb" -> via("Vibrator.hasVibrator（仅肯定的存在报告，不触发振动）", "vibrator.present")
            else -> null
        }
    }
}
