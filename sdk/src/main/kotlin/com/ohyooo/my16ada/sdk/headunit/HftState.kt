
package com.ohyooo.my16ada.sdk.headunit

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.ReadTrace
import com.ohyooo.my16ada.sdk.Reading


internal class HftState(private val app: Context, emit: (List<Reading>) -> Unit) : BroadcastReceiver() {


    @Volatile
    private var sink: ((List<Reading>) -> Unit)? = emit
    private val action = "com.mitsubishielectric.ada.action.hft.ACTION_HFT_CALL_STATE_CHANGE"
    private val prefix = "com.mitsubishielectric.ada.extra.hft.EXTRA_CALL_"
    private val fields = mapOf(
        "PRIMARY_ID" to "主通话槽编号", "SECONDARY_ID" to "次通话槽编号",
        "PRIMARY_STATE" to "主通话状态", "SECONDARY_STATE" to "次通话状态",
        "PRIMARY_EMERGENCY_MODE" to "主通话紧急模式", "SECONDARY_EMERGENCY_MODE" to "次通话紧急模式",
        "PREVIOUS_PRIMARY_STATE" to "前次主通话状态", "PREVIOUS_SECONDARY_STATE" to "前次次通话状态"
    )
    private val gate = "com.mitsubishielectric.ada.permission.VEHICLE_RW"
    private val note = "系统按 VEHICLE_RW 过滤发送者，无法区分同权限的其他系统应用"

    @Volatile
    private var registered = false
    private fun trustedGate(): Boolean {
        val pm = app.packageManager
        val def = pm.getPermissionInfo(gate, 0)
        val hft = "com.mitsubishielectric.ada.appservice.hft"
        if (def.packageName != "com.mitsubishielectric.ada.util.vehiclerw") return false
        val level = def.protectionLevel and PermissionInfo.PROTECTION_MASK_BASE
        if (level != PermissionInfo.PROTECTION_SIGNATURE && level != PermissionInfo.PROTECTION_SIGNATURE_OR_SYSTEM) return false
        for (pkg in listOf(def.packageName, hft)) {
            val a = pm.getApplicationInfo(pkg, 0)
            if (!a.enabled || (a.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0) return false
        }
        return pm.checkPermission(gate, hft) == PackageManager.PERMISSION_GRANTED
    }

    fun start() {
        val state = try {
            if (!trustedGate()) throw SecurityException()
            if (sink == null) return
            try {
                app.registerReceiver(this, IntentFilter(action), gate, null)
                registered = true
            } finally {

                if (!registered || sink == null) unregister()
            }
            DataState.WAITING
        } catch (caught: PackageManager.NameNotFoundException) {
            ReadTrace.failure(caught)
            DataState.UNAVAILABLE
        } catch (caught: SecurityException) {
            ReadTrace.failure(caught)
            DataState.DENIED
        } catch (caught: RuntimeException) {
            ReadTrace.failure(caught)
            DataState.ERROR
        }
        sink?.invoke(
            listOf(
                Reading(
                    "hu.hft.broadcast", "通话状态广播", "原厂电话", null, state = state, source = action,
                    detail = if (registered) note else "缺少可信的 HFT/VEHICLE_RW 或权限"
                )
            )
        )
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (!registered || sink == null || intent.action != action) return
        fun fieldRows(read: Boolean) = fields.map { [key, label] ->
            val value = if (read) intent.getIntExtra(prefix + key, Int.MIN_VALUE).takeUnless { it == Int.MIN_VALUE } else null
            Reading(
                "hu.hft.call.$key", label, "原厂电话", value?.toString(),
                state = if (value == null) DataState.INVALID else DataState.OK, source = action,
                detail = "$note，原厂广播字段 $key", valueType = "Int"
            )
        }

        val rows = try {
            fieldRows(true)
        } catch (caught: RuntimeException) {
            ReadTrace.failure(caught)
            fieldRows(false)
        }
        val hasValue = rows.any { it.state == DataState.OK }
        sink?.invoke(
            rows + Reading(
                "hu.hft.broadcast", "通话状态广播", "原厂电话", if (hasValue) "已收到" else null,
                state = if (hasValue) DataState.OK else DataState.INVALID, source = action, detail = note
            )
        )
    }

    fun retire() {
        sink = null
    }

    private fun unregister() {
        registered = false
        try {
            app.unregisterReceiver(this)
        } catch (caught: RuntimeException) {
            ReadTrace.failure(caught)

        }
    }

    fun stop() {
        retire()
        if (registered) unregister()
    }
}
