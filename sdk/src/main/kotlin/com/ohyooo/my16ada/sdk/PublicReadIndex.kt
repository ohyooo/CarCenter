
package com.ohyooo.my16ada.sdk




internal const val PUBLIC_ASSOCIATION_COUNT = 52


internal fun publicAssociationAt(index: Int): CatalogEntry = when (index) {
    0 -> binderAssociation("60fa9166386580a80280c70c", "Android与其他接口", "getCurrentModeType", "android.app.IUiModeManager", "3 ()I")
    1 -> binderAssociation("8c83b3a1deb035448f15cedd", "Android与其他接口", "getNightMode", "android.app.IUiModeManager", "5 ()I")
    2 -> binderAssociation("1fc69f5bc11adc5a4d3e8096", "Android与其他接口", "getActivityInfo", "android.content.pm.IPackageManager", "11 (Landroid/content/ComponentName;II)Landroid/content/pm/ActivityInfo;")
    3 -> binderAssociation("8b1afb6f24678da5c425e0cc", "Android与其他接口", "getApplicationEnabledSetting", "android.content.pm.IPackageManager", "56 (Ljava/lang/String;I)I")
    4 -> binderAssociation("fe7f7c6469a02851335d6dd8", "Android与其他接口", "getApplicationInfo", "android.content.pm.IPackageManager", "10 (Ljava/lang/String;II)Landroid/content/pm/ApplicationInfo;")
    5 -> binderAssociation("3bb6426514f069718a24d0e4", "Android与其他接口", "getComponentEnabledSetting", "android.content.pm.IPackageManager", "54 (Landroid/content/ComponentName;I)I")
    6 -> binderAssociation("25a6d0fb1c79a511618d0fbb", "Android与其他接口", "getSystemAvailableFeatures", "android.content.pm.IPackageManager", "64 ()[Landroid/content/pm/FeatureInfo;")
    7 -> binderAssociation("2f0eec9dc720618cbb137bcd", "Android与其他接口", "getSystemSharedLibraryNames", "android.content.pm.IPackageManager", "63 ()[Ljava/lang/String;")
    8 -> binderAssociation("54f301569bf3e2131fbb57bf", "Android与其他接口", "hasSystemFeature", "android.content.pm.IPackageManager", "65 (Ljava/lang/String;)Z")
    9 -> binderAssociation("a448268d4d01fd0f521b20bc", "Android与其他接口", "isSafeMode", "android.content.pm.IPackageManager", "67 ()Z")
    10 -> binderAssociation("17a7bf76047117c81ea40bbc", "Android与其他接口", "queryIntentActivities", "android.content.pm.IPackageManager", "28 (Landroid/content/Intent;Ljava/lang/String;II)Ljava/util/List;")
    11 -> binderAssociation("b9ce56cdcad28ff57495dd71", "Android与其他接口", "onInputDevicesChanged", "android.hardware.input.IInputDevicesChangedListener", "1 ([I)V", "CALLBACK")
    12 -> binderAssociation("6d4a905db800385fd4fc666c", "Android与其他接口", "getInputDeviceIds", "android.hardware.input.IInputManager", "2 ()[I")
    13 -> binderAssociation("4f66a8f2c36de8be288c5f8a", "Android与其他接口", "hasKeys", "android.hardware.input.IInputManager", "3 (II[I[Z)Z")
    14 -> binderAssociation("ecd82ec5a8d2093132a2162b", "Android与其他接口", "getActiveNetworkInfo", "android.net.IConnectivityManager", "3 ()Landroid/net/NetworkInfo;")
    15 -> binderAssociation("9e0ae7750c8402a3ef747684", "Android与其他接口", "getAllNetworkInfo", "android.net.IConnectivityManager", "6 ()[Landroid/net/NetworkInfo;")
    16 -> binderAssociation("ac0e769f54b1ad3deaa66373", "Android与其他接口", "getNetworkInfo", "android.net.IConnectivityManager", "5 (I)Landroid/net/NetworkInfo;")
    17 -> binderAssociation("0a5379713d180ac95a3f757f", "Android与其他接口", "getNetworkPreference", "android.net.IConnectivityManager", "2 ()I")
    18 -> binderAssociation("f5c56598e7c1019120bd1050", "Android与其他接口", "isActiveNetworkMetered", "android.net.IConnectivityManager", "12 ()Z")
    19 -> binderAssociation("870d42860f2bc6e5e2b8b244", "Android与其他接口", "getRotation", "android.view.IWindowManager", "60 ()I")
    20 -> CatalogEntry("1eb651f97227106ec08a89c5", "导航与传感器", "AndroidAPI", "getDefaultSensor",
        "APP/framework/framework.odex Landroid/hardware/SensorManager;", "(I)Landroid/hardware/Sensor;", "APP/framework/framework.odex",
        "JVM_SIGNATURE_PARSED", "IMPLEMENTED", "headunit", listOf("hu.sensor.defaultLight"), "start", "", "QUERY")
    21 -> binderAssociation("7dd7b44b306b137a831c4236", "系统与电源", "getDisplayIds", "android.hardware.display.IDisplayManager", "2 ()[I")
    22 -> binderAssociation("38ae121d96afa08451885931", "系统与电源", "onDisplayEvent", "android.hardware.display.IDisplayManagerCallback", "1 (II)V", "CALLBACK")
    23 -> binderAssociation("78daa5d82516d921118dbc5a", "连接与电话", "getAdapterConnectionState", "android.bluetooth.IBluetooth", "21 ()I")
    24 -> binderAssociation("74f188d5f3f000429bca54b4", "连接与电话", "getBluetoothState", "android.bluetooth.IBluetooth", "3 ()I")
    25 -> binderAssociation("3801ae6a7b8886247519fdcd", "连接与电话", "getProfileConnectionState", "android.bluetooth.IBluetooth", "22 (I)I")
    26 -> binderAssociation("51dab226e6bbf46e9d67e5ef", "连接与电话", "getScanMode", "android.bluetooth.IBluetooth", "11 ()I")
    27 -> binderAssociation("19ab35b664362af6dd71196f", "连接与电话", "isDiscovering", "android.bluetooth.IBluetooth", "19 ()Z")
    28 -> binderAssociation("01f72335f8b9d75a76730e38", "连接与电话", "isEnabled", "android.bluetooth.IBluetooth", "1 ()Z")
    29 -> binderAssociation("79bd6a41094dfa6ab1c1fb7c", "连接与电话", "isEnabled", "android.bluetooth.IBluetoothManager", "5 ()Z")
    30 -> binderAssociation("a6d7255ea2e20297b9305899", "连接与电话", "getDhcpInfo", "android.net.wifi.IWifiManager", "21 ()Landroid/net/DhcpInfo;")
    31 -> binderAssociation("afba45ddc66e6273296d21d4", "连接与电话", "getWifiEnabledState", "android.net.wifi.IWifiManager", "15 ()I")
    32 -> binderAssociation("74277b67b041e7e1d006b40f", "音频与媒体", "getMode", "android.media.IAudioService", "26 ()I")
    33 -> binderAssociation("2900ce9e35d0c192ae7fd87e", "音频与媒体", "getRingerMode", "android.media.IAudioService", "21 ()I")
    34 -> binderAssociation("9b4f95c3762780666e7f65f1", "音频与媒体", "getStreamMaxVolume", "android.media.IAudioService", "16 (I)I")
    35 -> binderAssociation("25ee8228d7f5b21cb2fc01b9", "音频与媒体", "getStreamVolume", "android.media.IAudioService", "14 (I)I")
    36 -> binderAssociation("51a6384248d9e596f7660cec", "音频与媒体", "getVibrateSetting", "android.media.IAudioService", "23 (I)I")
    37 -> binderAssociation("a1decf21e550293446787513", "音频与媒体", "isBluetoothScoOn", "android.media.IAudioService", "35 ()Z")
    38 -> binderAssociation("d952c3f15bfb1771e8b41c8d", "音频与媒体", "isSpeakerphoneOn", "android.media.IAudioService", "33 ()Z")
    39 -> binderAssociation("48853771cf644f8385123d7a", "音频与媒体", "shouldVibrate", "android.media.IAudioService", "24 (I)Z")
    40 -> binderAssociation("98fa9332c459e61cc09a99b5", "连接与电话", "getDeviceList", "android.hardware.usb.IUsbManager", "1 (Landroid/os/Bundle;)V")
    41 -> binderAssociation("ad3bc6004b00fe46ad7331a2", "连接与电话", "getConnectionInfo", "android.net.wifi.IWifiManager", "12 ()Landroid/net/wifi/WifiInfo;")
    42 -> binderAssociation("972d2c76c90a6aff32f75e20", "系统与电源", "getDisplayInfo", "android.hardware.display.IDisplayManager", "1 (I)Landroid/view/DisplayInfo;")
    43 -> binderAssociation("b2041a4d3f3d379eff7dea78", "系统与电源", "isScreenOn", "android.os.IPowerManager", "9 ()Z")
    44 -> binderAssociation("b1980d4268b3896e0d1a1fdb", "系统与电源", "hasVibrator", "android.os.IVibratorService", "1 ()Z")
    45 -> binderAssociation("f77d0f27744a16aa7112f103", "Android与其他接口", "getPackageInfo", "android.content.pm.IPackageManager", "1 (Ljava/lang/String;II)Landroid/content/pm/PackageInfo;")
    46 -> binderAssociation("e273bcab5748778c0e404d73", "Android与其他接口", "getPermissionInfo", "android.content.pm.IPackageManager", "6 (Ljava/lang/String;I)Landroid/content/pm/PermissionInfo;")
    47 -> binderAssociation("3f1bdc893633042679ae7b21", "Android与其他接口", "getInputDevice", "android.hardware.input.IInputManager", "1 (I)Landroid/view/InputDevice;")
    48 -> binderAssociation("16f1a11a7474c7f9f2eea1d9", "系统与电源", "getVolumeState", "IMountService", "10 (Ljava/lang/String;)Ljava/lang/String;")
    49 -> binderAssociation("051cb777bfd7e4dcdfddbef4", "导航与传感器", "getAllProviders", "android.location.ILocationManager", "12 ()Ljava/util/List;")
    50 -> binderAssociation("08830b1cdfc42de2cf452875", "导航与传感器", "getProviders", "android.location.ILocationManager", "13 (Landroid/location/Criteria;Z)Ljava/util/List;")
    51 -> binderAssociation("aead0a3e0bd1d6f70bd9bc7b", "导航与传感器", "getProviderProperties", "android.location.ILocationManager", "16 (Ljava/lang/String;)Lcom/android/internal/location/ProviderProperties;")
    else -> error("Invalid public association index")
}


internal val publicSummaryEntries = listOf(
    binderAssociation("7ae69fbf90c9a60fa9231698", "连接与电话", "listBonds", "android.bluetooth.IBluetooth", "28 ()[Ljava/lang/String;"),
    binderAssociation("255b7177bcfcc77f9e24c17f", "导航与传感器", "getBestProvider", "android.location.ILocationManager", "14 (Landroid/location/Criteria;Z)Ljava/lang/String;"),
    binderAssociation("3e167ae8ac9e821e51c79b0e", "连接与电话", "getCurrentAccessory", "android.hardware.usb.IUsbManager", "3 ()Landroid/hardware/usb/UsbAccessory;")
)

private fun binderAssociation(id: String, group: String, name: String, owner: String,
                              signature: String, operation: String = "QUERY"): CatalogEntry =
    CatalogEntry(id, group, "Binder", name, owner, signature, "APP/framework/framework.odex",
        "JVM_SIGNATURE_PARSED", "DECLARED_ONLY", "", operation = operation)
