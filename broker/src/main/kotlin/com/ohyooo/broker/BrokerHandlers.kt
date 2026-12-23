
package com.ohyooo.broker

import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.atomic.AtomicInteger

internal fun checkSystemService(name: String): IBinder? =
    Class.forName("android.os.ServiceManager").getMethod("checkService", String::class.java)
        .invoke(null, name) as IBinder?

internal suspend fun dispatchBrokerRequest(request: JSONObject): JSONObject {
    val start = SystemClock.elapsedRealtime()
    val id = request.getString("id")
    val opName = request.getString("op")
    val record = JSONObject()
        .put("id", id)
        .put("op", opName)
        .put("time", System.currentTimeMillis())
        .put("uid", Process.myUid())
        .put("pid", Process.myPid())
        .put("stage", "dispatch")
        .put("status", "ERROR")
    Log.v(BROKER_TAG, record.toString())
    try {
        when (BrokerOp.valueOf(opName)) {
            BrokerOp.PING -> {
                record.put("api", Build.VERSION.SDK_INT)
                    .put("serviceManager", checkSystemService("power") != null)
            }
            BrokerOp.REFLECT_CALL -> handleReflectCall(request, record)
            BrokerOp.BINDER_CALL -> handleBinderCall(request, record)
            BrokerOp.READ_FILE_COUNT -> handleReadFileCount(request, record)
            BrokerOp.LISTENER_PROBE -> handleListenerProbe(request, record)
        }
        currentCoroutineContext().ensureActive()
        record.put("stage", "complete").put("status", "OK")
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        val cause = (failure as? InvocationTargetException)?.targetException ?: failure
        record.put("exception", cause.javaClass.name)
            .put("reason", cause.message.orEmpty().take(512))
    }
    record.put("probeMs", SystemClock.elapsedRealtime() - start)
    if (record.has("exception")) Log.e(BROKER_TAG, record.toString()) else Log.i(BROKER_TAG, record.toString())
    return record
}

private suspend fun resolveBinder(
    record: JSONObject,
    lookup: BrokerLookup,
    service: String,
    descriptor: String,
    pkg: String
): IBinder = record.measure("bind") {
    record.put("service", service).put("descriptor", descriptor)
    val binder = when (lookup) {
        BrokerLookup.SYSTEM_SERVICE -> {
            record.put("lookup", "ServiceManager.checkService")
            checkSystemService(service)
        }
        BrokerLookup.PEEK_SERVICE -> {
            record.put("lookup", "ActivityManager.peekService")
            val manager = Class.forName("android.app.ActivityManagerNative").getMethod("getDefault").invoke(null)
            val peek = Class.forName("android.app.IActivityManager")
                .getMethod("peekService", Intent::class.java, String::class.java)
            val explicit = Intent(descriptor).setClassName(pkg, service)
            val first = peek.invoke(manager, explicit, null) as IBinder?
            if (first?.interfaceDescriptor == descriptor) first else {
                record.put("packageLookup", true)
                peek.invoke(manager, Intent(descriptor).setPackage(pkg), null) as IBinder? ?: first
            }
        }
    }
    checkNotNull(binder) { "No published Binder for ${lookup.name}" }
    record.put("actualDescriptor", binder.interfaceDescriptor).put("ping", binder.pingBinder())
    Log.d(BROKER_TAG, record.toString())
    check(record.getBoolean("ping")) { "Binder ping failed" }
    check(record.getString("actualDescriptor") == descriptor) { "Binder descriptor mismatch" }
    currentCoroutineContext().ensureActive()
    binder
}

private suspend fun handleReflectCall(request: JSONObject, record: JSONObject) {
    val service = request.getString("service")
    val descriptor = request.getString("descriptor")
    val method = request.getString("method")
    record.put("method", method)
    val stub = Class.forName("$descriptor\$Stub")
    val field = stub.getDeclaredField("TRANSACTION_$method")
    field.isAccessible = true
    record.put("tx", field.getInt(null))
    val binder = resolveBinder(record, BrokerLookup.SYSTEM_SERVICE, service, descriptor, "")
    val proxy = stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
    val result = record.measure("transaction") {
        requireNotNull(Class.forName(descriptor).getMethod(method).invoke(proxy))
    }
    record.put("accepted", true)
    when (result) {
        is Boolean -> record.put("valueType", "BOOLEAN").put("value", result)
        is Int -> record.put("valueType", "INT").put("value", result)
        is Long -> record.put("valueType", "LONG").put("value", result)
        is Double -> record.put("valueType", "DOUBLE").put("value", result)
        is String -> record.put("valueType", "STRING").put("value", result)
        is Array<*> -> record.put("valueType", "ARRAY").put("arrayLength", result.size)
        else -> record.put("valueType", result.javaClass.name).put("value", result.toString())
    }
}

private suspend fun handleBinderCall(request: JSONObject, record: JSONObject) {
    val lookup = BrokerLookup.valueOf(request.getString("lookup"))
    val service = request.getString("service")
    val descriptor = request.getString("descriptor")
    val pkg = request.optString("pkg", service.substringBeforeLast('.'))
    val tx = request.getInt("tx")
    val replyType = BrokerReplyType.valueOf(request.getString("replyType"))
    val maxReplyBytes = request.optInt("maxReplyBytes", 0)
    val intArgs = request.optJSONArray("intArgs") ?: JSONArray()
    val args = List(intArgs.length()) { index -> intArgs.getInt(index) }
    record.put("tx", tx).put("args", args.toString())
    val binder = resolveBinder(record, lookup, service, descriptor, pkg)
    binder.callParcel(record, descriptor, tx, { data -> args.forEach(data::writeInt) }) { reply ->
        val available = reply.dataAvail()
        record.put("replyAvail", available)
        when (replyType) {
            BrokerReplyType.BOOLEAN -> record.put("valueType", "BOOLEAN").put("value", reply.booleanValue())
            BrokerReplyType.INT -> record.put("valueType", "INT").put("value", reply.readInt())
            BrokerReplyType.BYTE_ARRAY -> {
                if (maxReplyBytes > 0) check(available in 4..maxReplyBytes)
                val start = reply.dataPosition()
                val length = reply.readInt()
                require(length == -1 || length in 0..reply.dataAvail())
                val bytes = if (length == -1) null else {
                    reply.setDataPosition(start)
                    requireNotNull(reply.createByteArray()).also { require(it.size == length) }
                }
                record.put("valueType", "BYTE_ARRAY")
                    .put("valueBase64", if (bytes == null) JSONObject.NULL else Base64.encodeToString(bytes, Base64.NO_WRAP))
            }
        }
        Unit
    }
}

private fun handleReadFileCount(request: JSONObject, record: JSONObject) {
    val path = request.getString("path")
    require(path.startsWith("/")) { "Absolute file path required" }
    val prefix = request.optString("linePrefix", "")
    val file = File(path)
    record.put("path", file.path).put("stage", "file")
    val count = file.bufferedReader().use { reader ->
        if (prefix.isEmpty()) reader.lineSequence().count()
        else reader.lineSequence().count { it.startsWith(prefix) }
    }
    record.put("matchCount", count)
}

private suspend fun handleListenerProbe(request: JSONObject, record: JSONObject) {
    val service = request.getString("service")
    val descriptor = request.getString("descriptor")
    val pkg = request.optString("pkg", service.substringBeforeLast('.'))
    val addTx = request.getInt("addTx")
    val removeTx = request.getInt("removeTx")
    val callbackDescriptor = request.getString("callbackDescriptor")
    val codesArray = request.getJSONArray("eventCodes")
    val eventCodes = HashSet<Int>(codesArray.length()).apply {
        for (index in 0 until codesArray.length()) add(codesArray.getInt(index))
    }
    record.put("tx", addTx).put("removeTx", removeTx).put("args", callbackDescriptor)
    val binder = resolveBinder(record, BrokerLookup.PEEK_SERVICE, service, descriptor, pkg)
    val possibleReplay = AtomicInteger()
    val otherEvents = AtomicInteger()
    val listener = object : Binder() {
        init {
            attachInterface(null, callbackDescriptor)
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code !in eventCodes) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(callbackDescriptor)
            if (code == 1 && addTx == 4 && callbackDescriptor == "com.mitsubishielectric.ada.app.androidauto.IAndroidAutoServiceListener") {
                possibleReplay.incrementAndGet()
            } else {
                otherEvents.incrementAndGet()
            }
            reply?.writeNoException()
            return true
        }
    }
    fun send(tx: Int): Boolean = binder.callParcel(record, descriptor, tx, {
        it.writeStrongBinder(listener)
    }) { it.booleanValue() }

    var failure: Exception? = null
    var rejected = false
    try {
        val accepted = send(addTx)
        rejected = !accepted
        record.put("stage", "registration").put("registered", accepted)
        check(accepted) { "Listener registration refused" }
    } catch (error: Exception) {
        failure = error
        throw error
    } finally {
        if (!rejected) {
            val stage = record.getString("stage")
            try {
                val removed = send(removeTx)
                record.put("stage", "removal").put("unregistered", removed)
                check(removed) { "Listener removal refused" }
            } catch (error: Exception) {
                record.put("removeError", error.toString().take(512))
                if (failure == null) throw error
            } finally {
                if (failure != null) record.put("stage", stage)
            }
        }
    }
    val navigation = possibleReplay.get()
    val other = otherEvents.get()
    record.put("callbacks", navigation + other)
        .put("possibleInitialCallbacks", minOf(navigation, 1))
        .put("additionalCallbacks", other + (navigation - 1).coerceAtLeast(0))
        .put("eventDelivery", if (other > 0 || navigation > 1) "OBSERVED" else "UNKNOWN")
        .put("eventDeliveryNote", "回调计数可能包含注册初值；立即注销不能证明后续通知")
        .put("value", "registered_and_removed")
}

private fun Parcel.booleanValue(): Boolean = when (readInt()) {
    0 -> false
    1 -> true
    else -> error("Invalid boolean reply")
}

private inline fun <T> IBinder.callParcel(
    record: JSONObject,
    descriptor: String,
    tx: Int,
    encode: (Parcel) -> Unit = {},
    decode: (Parcel) -> T
): T {
    val data = Parcel.obtain()
    val reply = Parcel.obtain()
    try {
        data.writeInterfaceToken(descriptor)
        encode(data)
        val removal = tx == record.optInt("removeTx", -1)
        val accepted = record.measure(if (removal) "removeTransaction" else "transaction") {
            transact(tx, data, reply, 0)
        }
        record.put(if (removal) "removeAccepted" else "accepted", accepted)
        check(accepted) { "Transaction not handled" }
        record.put("stage", if (removal) "removeReply" else "reply")
        check(reply.dataAvail() >= 4)
        reply.readException()
        return record.measure(if (removal) "removeDecode" else "decode") {
            check(reply.dataAvail() >= 4)
            val value = decode(reply)
            check(reply.dataAvail() == 0)
            value
        }
    } finally {
        reply.recycle()
        data.recycle()
    }
}
