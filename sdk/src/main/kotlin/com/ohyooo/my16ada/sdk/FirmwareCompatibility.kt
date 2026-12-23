
package com.ohyooo.my16ada.sdk

import android.os.Build


public object FirmwareCompatibility {
    public const val SUPPORTED_FINGERPRINT: String = "Honda/Andromeda/vcm30t30:4.2.2/1.F1A6.91/80:user/release-keys"
    public val vendorSupported: Boolean get() = Build.FINGERPRINT == SUPPORTED_FINGERPRINT

    public fun unsupported(id: String, label: String, group: String): Reading = Reading(
        id, label, group, null, state = DataState.UNSUPPORTED, source = "Build.FINGERPRINT",
        detail = "当前系统版本与 MY16ADA 1.F1A6.91 / 80 不匹配，已禁用厂商 Binder 读取。"
    )
}
