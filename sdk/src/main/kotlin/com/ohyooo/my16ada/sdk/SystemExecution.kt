
package com.ohyooo.my16ada.sdk

import android.content.Context


public enum class ExecutionRoute { APP_BINDER, APP_FILE, ROOT_BINDER, ROOT_FILE, ROOT_DEVICE }


public enum class AccessStatus {
    APP_GRANTED, ROOT_GRANTED, VENDOR_AUTH_REQUIRED, SIGNATURE_REQUIRED,
    WHITELIST_REQUIRED, UNSUPPORTED, UNKNOWN
}


public enum class SystemRequest(public val id: String, internal val code: Int = 0) {
    SCREEN_ON("power.isScreenOn"),
    NETWORK_COUNT("network_management.listInterfaces"),
    INIT_MOUNTS("linux.init.mounts"),
    VEHICLE_LIGHT("vehicle.mitsubishi.12.0", 12),
    DATABASE("database.connection", 6),
    AIR("vehicle.air", 3),
    ECO("vehicle.eco", 22),
    CPU("vehicle.cpu", 152),
    HFT("hu.hft", 3),
    WIFI("hu.wifi", 10),
    CLOCK("hu.clock", 4),
    DISPLAY("hu.display", 19),
    UPDATE("hu.update", 10),
    APP("hu.app", 20),
    ANDROID_AUTO("hu.androidauto", 6),
    MIRROR("hu.mirror", 15),
    LOG("hu.log", 3),
    SCREENSHOT("hu.screenshot", 2),
    DIAG("hu.diag", 9),
    AA_EVENTS("hu.aaevents", 4);

    internal val permission: String? get() = when (this) {
        SCREEN_ON, VEHICLE_LIGHT, INIT_MOUNTS -> null
        NETWORK_COUNT -> "android.permission.CONNECTIVITY_INTERNAL"
        DIAG -> "com.mitsubishielectric.ada.permission.diag.ACCESS_DIAG_SERVICE"
        SCREENSHOT -> "com.mitsubishielectric.ada.permission.screenshot.ACCESS_SCREENSHOT_SERVICE"
        else -> My16Ada.VEHICLE_RW
    }

    internal val channel: String? get() = when (this) {
        SCREEN_ON, NETWORK_COUNT, INIT_MOUNTS, AA_EVENTS -> null
        VEHICLE_LIGHT -> id
        DATABASE -> "database.VehicleInfoManager.6"
        CPU -> "vehicle.cpu.152.0.0"
        else -> "$id.$code"
    }
}


public data class SystemResult(
    val route: ExecutionRoute,
    val status: AccessStatus,
    val details: String
)


public interface SystemExecutor {
    public fun setRootEnabled(value: Boolean) {}
    public suspend fun execute(request: SystemRequest): SystemResult
}


public object SystemExecution {
    @Volatile private var provider: ((Context) -> SystemExecutor)? = null

    public fun register(factory: (Context) -> SystemExecutor) {
        provider = factory
    }

    internal fun create(context: Context): SystemExecutor? = provider?.invoke(context)
}
