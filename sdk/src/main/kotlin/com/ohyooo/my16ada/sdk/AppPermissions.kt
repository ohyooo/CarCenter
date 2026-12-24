package com.ohyooo.my16ada.sdk

import android.content.Context
import android.content.pm.PackageManager
import java.util.Collections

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
