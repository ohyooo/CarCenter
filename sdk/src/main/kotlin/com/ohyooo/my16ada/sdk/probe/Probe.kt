
package com.ohyooo.my16ada.sdk.probe

import android.content.Context
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.util.Base64
import com.ohyooo.my16ada.sdk.vehicle.decodeCpuVersionBytes
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import com.ohyooo.broker.BrokerClient
import com.ohyooo.broker.BrokerOp
import com.ohyooo.my16ada.sdk.AccessStatus
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.SystemRequest
import java.io.File
import java.lang.reflect.InvocationTargetException

internal const val PROBE_TAG: String = "BinderBroker"
private const val INIT_MOUNTS_PATH = "/proc/1/mountstats"
private const val INIT_MOUNTS_PREFIX = "device "

internal inline fun <T> JSONObject.measure(stage: String, block: () -> T): T {
    put("stage", stage)
    val start = SystemClock.elapsedRealtime()
    try {
        return block()
    } finally {
        put("${stage}Ms", SystemClock.elapsedRealtime() - start)
    }
}

private fun valueStateFor(request: SystemRequest, value: Any): DataState = when (request) {
    SystemRequest.AA_EVENTS -> DataState.WAITING
    SystemRequest.DISPLAY -> if (value == 0 || value == 1) DataState.CACHED else DataState.INVALID
    SystemRequest.CPU -> if (value === JSONObject.NULL) DataState.UNAVAILABLE else DataState.CACHED
    SystemRequest.DATABASE, SystemRequest.AIR, SystemRequest.ECO, SystemRequest.UPDATE, SystemRequest.LOG -> DataState.CACHED
    SystemRequest.VEHICLE_LIGHT -> if (value == -1) DataState.INVALID else DataState.CACHED
    else -> DataState.OK
}
private fun valueNoteFor(request: SystemRequest, value: Any): String? = when {
    request == SystemRequest.AA_EVENTS -> "回调计数可能包含注册初值；立即注销不能证明后续通知"
    value != 0 -> null
    request == SystemRequest.UPDATE -> "进程内状态的初始值为0，不能据此确认更新任务结束"
    request == SystemRequest.LOG -> "0可能是默认值，不能确认日志已关闭或正在采集"
    else -> null
}


internal suspend fun probeApp(request: SystemRequest, app: Context): JSONObject {
    val start = SystemClock.elapsedRealtime()
    val record = JSONObject()
        .put("stage", "permission")
        .put("request", request.name)
        .put("interface", request.id)
        .put("time", System.currentTimeMillis())
        .put("uid", Process.myUid())
        .put("pid", Process.myPid())
        .put("args", "[]")
        .put("status", AccessStatus.UNKNOWN.name)
    Log.v(PROBE_TAG, record.toString())
    try {
        request.permission?.let { permission ->
            record.put("permission", permission)
            val grant = app.checkCallingOrSelfPermission(permission)
            record.put("permissionResult", grant)
            if (grant != PackageManager.PERMISSION_GRANTED) {
                record.put("permissionState", "DENIED")
                throw SecurityException("未授予 $permission")
            }
            record.put("permissionState", "GRANTED")
        }
        val value: Any = when (request) {
            SystemRequest.SCREEN_ON -> framework(record, "power", "android.os.IPowerManager", "isScreenOn")
            SystemRequest.NETWORK_COUNT -> (framework(
                record,
                "network_management",
                "android.os.INetworkManagementService",
                "listInterfaces"
            ) as Array<*>).size
            SystemRequest.INIT_MOUNTS -> {
                val file = File(INIT_MOUNTS_PATH)
                record.put("path", file.path).put("stage", "file")
                file.bufferedReader().use { reader ->
                    reader.lineSequence().count { it.startsWith(INIT_MOUNTS_PREFIX) }.also { check(it > 0) }
                }
            }
            else -> AppBinding(app).use { vendorProbe(request, record, it) }
        }
        currentCoroutineContext().ensureActive()
        val state = valueStateFor(request, value)
        valueNoteFor(request, value)?.let { record.put("valueNote", it) }
        record.put("value", value)
            .put("valueState", state.name)
            .put("stage", "complete")
            .put("status", AccessStatus.APP_GRANTED.name)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        val cause = (failure as? InvocationTargetException)?.targetException ?: failure
        record.put("exception", cause.javaClass.name).put("reason", cause.message.orEmpty().take(512))
        if (record.optString("stage") == "decode") record.put("valueState", DataState.INVALID.name)
    }
    record.put("probeMs", SystemClock.elapsedRealtime() - start)
    if (record.has("exception")) Log.e(PROBE_TAG, record.toString()) else Log.i(PROBE_TAG, record.toString())
    return record
}

internal suspend fun probeViaBroker(
    request: SystemRequest,
    broker: BrokerClient,
    validateSession: () -> Unit
): JSONObject {
    val start = SystemClock.elapsedRealtime()
    val record = JSONObject()
        .put("stage", "contract")
        .put("request", request.name)
        .put("interface", request.id)
        .put("time", System.currentTimeMillis())
        .put("args", "[]")
        .put("status", AccessStatus.UNKNOWN.name)
    request.permission?.let { record.put("permission", it) }
    try {
        val [op, payload] = when (request) {
            SystemRequest.SCREEN_ON -> BrokerCommand(
                BrokerOp.REFLECT_CALL,
                JSONObject()
                    .put("service", "power")
                    .put("descriptor", "android.os.IPowerManager")
                    .put("method", "isScreenOn")
            )
            SystemRequest.NETWORK_COUNT -> BrokerCommand(
                BrokerOp.REFLECT_CALL,
                JSONObject()
                    .put("service", "network_management")
                    .put("descriptor", "android.os.INetworkManagementService")
                    .put("method", "listInterfaces")
            )
            SystemRequest.INIT_MOUNTS -> BrokerCommand(
                BrokerOp.READ_FILE_COUNT,
                JSONObject()
                    .put("path", INIT_MOUNTS_PATH)
                    .put("linePrefix", INIT_MOUNTS_PREFIX)
            )
            else -> buildVendorBrokerCommand(request, record)
        }
        validateSession()
        val response = broker.send(op, payload)
        validateSession()
        val keys = response.keys()
        while (keys.hasNext()) {
            val key = keys.next().toString()
            if (key != "id" && key != "op" && key != "status") record.put(key, response.get(key))
        }
        if (response.optString("status") == "OK") {
            val value: Any = when (request) {
                SystemRequest.NETWORK_COUNT -> response.getInt("arrayLength")
                SystemRequest.INIT_MOUNTS -> response.getInt("matchCount").also { check(it > 0) }
                SystemRequest.CPU -> {
                    record.put("stage", "decode")
                    val encoded = response.get("valueBase64")
                    if (encoded === JSONObject.NULL) JSONObject.NULL else {
                        require(encoded is String)
                        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
                        require(bytes.size <= 4096 && Base64.encodeToString(bytes, Base64.NO_WRAP) == encoded)
                        decodeCpuVersionBytes(bytes) ?: JSONObject.NULL
                    }
                }
                else -> response.get("value")
            }
            val state = valueStateFor(request, value)
            valueNoteFor(request, value)?.let { record.put("valueNote", it) }
            record.put("value", value)
                .put("valueState", state.name)
                .put("stage", "complete")
                .put("status", AccessStatus.ROOT_GRANTED.name)
        } else {
            record.put("status", AccessStatus.UNKNOWN.name)
            if (record.optString("stage") == "decode") record.put("valueState", DataState.INVALID.name)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        val cause = (failure as? InvocationTargetException)?.targetException ?: failure
        record.put("exception", cause.javaClass.name).put("reason", cause.message.orEmpty().take(512))
        if (record.optString("stage") == "decode") record.put("valueState", DataState.INVALID.name)
    }
    if (!record.has("probeMs")) record.put("probeMs", SystemClock.elapsedRealtime() - start)
    if (record.has("exception")) Log.e(PROBE_TAG, record.toString()) else Log.i(PROBE_TAG, record.toString())
    return record
}

internal suspend fun checkedBinder(
    record: JSONObject,
    name: String,
    descriptor: String,
    pkg: String = name.substringBeforeLast('.'),
    binding: AppBinding? = null
): IBinder = record.measure("bind") {
    record.put("service", name).put("descriptor", descriptor)
    val binder = if (binding != null) {
        record.put("lookup", "Context.bindService")
        binding.connect(pkg, name, descriptor)
    } else {
        record.put("lookup", "ServiceManager.checkService")
        Class.forName("android.os.ServiceManager").getMethod("checkService", String::class.java)
            .invoke(null, name) as IBinder?
    }
    checkNotNull(binder) { "No published Binder for $name" }
    record.put("actualDescriptor", binder.interfaceDescriptor).put("ping", binder.pingBinder())
    Log.d(PROBE_TAG, record.toString())
    check(record.getBoolean("ping")) { "Binder ping failed" }
    check(record.getString("actualDescriptor") == descriptor) { "Binder descriptor mismatch" }
    currentCoroutineContext().ensureActive()
    binder
}


private suspend fun framework(record: JSONObject, name: String, descriptor: String, method: String): Any {
    val stub = Class.forName("$descriptor\$Stub")
    val field = stub.getDeclaredField("TRANSACTION_$method")
    field.isAccessible = true
    record.put("tx", field.getInt(null))
    val binder = checkedBinder(record, name, descriptor)
    val proxy = stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
    return record.measure("transaction") {
        requireNotNull(Class.forName(descriptor).getMethod(method).invoke(proxy))
    }.also { record.put("accepted", true) }
}
