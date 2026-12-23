
package com.ohyooo.my16ada.sdk

import android.content.Context


public enum class DataState { OK, CACHED, WAITING, UNAVAILABLE, DENIED, UNSUPPORTED, INVALID, ERROR }


public enum class DatabaseFailure(internal val state: DataState, internal val note: String) {
    PERMISSION_UNCONFIRMED(DataState.ERROR, "未确认已授予 " + My16Ada.VEHICLE_RW),
    COMPONENT_CHECK_DENIED(DataState.DENIED, "系统拒绝查询原厂数据库服务信息，未绑定"),
    COMPONENT_MISMATCH(DataState.UNSUPPORTED, "原厂数据库服务配置未通过校验，未绑定"),
    BIND_DENIED(DataState.DENIED, "系统拒绝绑定原厂数据库服务"),
    BIND_UNAVAILABLE(DataState.UNAVAILABLE, "本次未取得有效的数据库服务连接"),
    INTERFACE_CHECK_DENIED(DataState.DENIED, "系统拒绝核对数据库接口，未发送读取"),
    INTERFACE_MISMATCH(DataState.UNSUPPORTED, "数据库服务接口不匹配，未发送读取"),
    READ_DENIED(DataState.DENIED, "数据库已绑定，读取阶段被拒"),
    SESSION_TIMEOUT(DataState.UNAVAILABLE, "车辆数据库服务响应超时，已忽略迟到结果"),
    PERMISSION_DENIED(DataState.DENIED, "未授予 " + My16Ada.VEHICLE_RW)
}


public class ReadingMatcher(prefixes: Collection<String>) {
    private val keys = prefixes.toHashSet().apply { remove("") }
    private val small = if (keys.size <= 8) keys.toTypedArray() else null


    private val parents = if (small != null) emptyList() else buildList<String> {
        for (prefix in keys.map { "$it." }.sorted()) {
            if (isEmpty() || !prefix.startsWith(last())) add(prefix)
        }
    }

    public fun matches(id: String): Boolean {

        if (small != null) {
            for (key in small) {
                if (id == key || (id.length > key.length && id[key.length] == '.' && id.startsWith(key))) return true
            }
            return false
        }

        if (id in keys) return true
        val match = parents.binarySearch(id)
        return match >= 0 || (match < -1 && id.startsWith(parents[-match - 2]))
    }
}


public data class Reading(
    val id: String,
    val label: String,
    val group: String,
    val value: String?,
    val unit: String? = null,
    val state: DataState = DataState.OK,
    val source: String = "",
    val observedAtMillis: Long = System.currentTimeMillis(),
    val detail: String = "",
    val sampledAtMillis: Long? = null,
    val valueType: String? = null
) {

    public class CallbackReceipt internal constructor(
        public val registeredAtElapsedMillis: Long,
        public val receivedAtElapsedMillis: Long,
        public val hasPayload: Boolean,
        public val cacheOnly: Boolean = false
    ) {

        internal fun attachTo(rows: List<Reading>) {
            for (row in rows) row.callbackReceipt = this
        }
    }


    public class SensorReceipt internal constructor(
        public val registeredAtElapsedMillis: Long,
        public val receivedAtElapsedMillis: Long
    ) {

        internal fun attachTo(row: Reading) {
            if (row.callbackReceipt == null && row.sensorReceipt == null) row.sensorReceipt = this
        }
    }


    public var callbackReceipt: CallbackReceipt? = null
        private set
    public var sensorReceipt: SensorReceipt? = null
        private set


    public var expired: Boolean = false
        internal set


    public var databaseFailure: DatabaseFailure? = null
        internal set


    public fun hasCallbackProof(): Boolean {
        val receipt = callbackReceipt ?: return false
        return receipt.hasPayload && receipt.registeredAtElapsedMillis > 0L &&
            receipt.receivedAtElapsedMillis > receipt.registeredAtElapsedMillis &&
            (!receipt.cacheOnly || state == DataState.CACHED)
    }


    public var requestStartedNanos: Long = 0
        internal set
}


internal fun Reading.withRequestStart(nanos: Long): Reading = apply {
    check(requestStartedNanos == 0L && callbackReceipt == null && sensorReceipt == null)
    requestStartedNanos = nanos
}


public interface DataProvider {
    public val id: String
    public fun start(context: Context, emit: (List<Reading>) -> Unit)
    public fun refresh()
    public fun stop()
}


public fun Reading.withExpiry(maxAgeMillis: Long, now: Long = System.currentTimeMillis()): Reading {
    require(maxAgeMillis >= 0)
    val base = sampledAtMillis ?: observedAtMillis
    return if (state == DataState.OK && now > base && now - base > maxAgeMillis)
        copy(state = DataState.CACHED).also { it.expired = true }
    else this
}
