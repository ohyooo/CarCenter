
package com.ohyooo.my16ada.sdk.probe

import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import org.json.JSONArray
import org.json.JSONObject
import com.ohyooo.broker.BrokerLookup
import com.ohyooo.broker.BrokerOp
import com.ohyooo.broker.BrokerReplyType
import com.ohyooo.my16ada.sdk.AccessStatus
import com.ohyooo.my16ada.sdk.FirmwareCompatibility
import com.ohyooo.my16ada.sdk.My16Ada
import com.ohyooo.my16ada.sdk.SystemRequest
import com.ohyooo.my16ada.sdk.database.databasePlans
import com.ohyooo.my16ada.sdk.headunit.Ack
import com.ohyooo.my16ada.sdk.headunit.Format
import com.ohyooo.my16ada.sdk.headunit.Watch
import com.ohyooo.my16ada.sdk.headunit.endpoints
import com.ohyooo.my16ada.sdk.vehicle.decodeCpuVersionBytes
import com.ohyooo.my16ada.sdk.vehicle.vehiclePlans
import java.util.concurrent.atomic.AtomicInteger

private const val DATABASE_COMPONENT =
    "com.mitsubishielectric.ada.framework.vehicledbmanager.VehicleDbManager"
private const val CPU_MAX_REPLY_BYTES = 4100

private val vehicleServices by lazy {
    vehiclePlans().filter { it.key in setOf("mitsubishi", "air", "eco", "cpu") }.associateBy { it.key }
}

private val headServices by lazy {
    val keys = SystemRequest.entries.mapNotNull { request -> request.id.takeIf { it.startsWith("hu.") }?.drop(3) }
    endpoints().filter { it.id in keys }.associateBy { it.id }
}

private val database by lazy { databasePlans.single { it.key == "VehicleInfoManager" } }

internal data class BrokerCommand(val op: BrokerOp, val payload: JSONObject)

internal fun buildVendorBrokerCommand(request: SystemRequest, record: JSONObject): BrokerCommand {
    record.put("stage", "contract")
    if (!FirmwareCompatibility.vendorSupported) {
        record.put("status", AccessStatus.UNSUPPORTED.name)
        error("Unsupported firmware")
    }
    record.put("tx", request.code)
    return when {
        request == SystemRequest.DATABASE -> {
            val query = database.queries.single { it.tx == request.code && it.name == "getErrorCode" }
            check(query.selector == "NONE" && query.type == "I")
            record.put("permission", My16Ada.VEHICLE_RW).put("method", query.name)
            BrokerCommand(
                BrokerOp.BINDER_CALL,
                JSONObject()
                    .put("lookup", BrokerLookup.PEEK_SERVICE.name)
                    .put("service", DATABASE_COMPONENT)
                    .put("pkg", DATABASE_COMPONENT.substringBeforeLast('.'))
                    .put("descriptor", database.descriptor)
                    .put("tx", query.tx)
                    .put("replyType", BrokerReplyType.INT.name)
            )
        }
        request.id.startsWith("vehicle.") -> {
            val key = request.id.substringAfter('.').substringBefore('.')
            val plan = vehicleServices.getValue(key)
            val query = plan.queries.single {
                it.tx == request.code && (request != SystemRequest.VEHICLE_LIGHT || it.id == request.id)
            }
            record.put("query", query.id)
            if (request != SystemRequest.VEHICLE_LIGHT) record.put("permission", My16Ada.VEHICLE_RW)
            val args = when (request) {
                SystemRequest.CPU -> listOf(0, 0)
                SystemRequest.VEHICLE_LIGHT -> listOf(0)
                else -> emptyList()
            }
            check(query.arg == args.firstOrNull())
            record.put("args", args.toString())
            val replyType = when (query.type) {
                "Z" -> BrokerReplyType.BOOLEAN
                "I" -> BrokerReplyType.INT
                "[]B" -> {
                    check(request == SystemRequest.CPU)
                    BrokerReplyType.BYTE_ARRAY
                }
                else -> error("Unsupported vehicle reply")
            }
            val payload = JSONObject()
                .put("lookup", BrokerLookup.PEEK_SERVICE.name)
                .put("service", plan.component)
                .put("pkg", plan.component.substringBeforeLast('.'))
                .put("descriptor", plan.descriptor)
                .put("tx", query.tx)
                .put("intArgs", JSONArray().apply { args.forEach(::put) })
                .put("replyType", replyType.name)
            if (replyType == BrokerReplyType.BYTE_ARRAY) payload.put("maxReplyBytes", CPU_MAX_REPLY_BYTES)
            BrokerCommand(BrokerOp.BINDER_CALL, payload)
        }
        else -> {
            val endpoint = headServices.getValue(request.id.removePrefix("hu."))
            record.put("permission", endpoint.permission)
            if (request == SystemRequest.AA_EVENTS) {
                val watch = endpoint.watches.single { it.add == request.code }
                check(watch.ack == Ack.TRUE && watch.remove == 5)
                record.put("removeTx", watch.remove).put("args", watch.callback)
                BrokerCommand(
                    BrokerOp.LISTENER_PROBE,
                    JSONObject()
                        .put("service", endpoint.component)
                        .put("pkg", endpoint.pkg)
                        .put("descriptor", endpoint.descriptor)
                        .put("addTx", watch.add)
                        .put("removeTx", watch.remove)
                        .put("callbackDescriptor", watch.callback)
                        .put("eventCodes", JSONArray().apply { watch.events.forEach { put(it.code) } })
                )
            } else {
                val query = endpoint.queries.single { it.tx == request.code }
                check(query.args.isEmpty() && query.format in setOf(Format.BOOL, Format.INT))
                record.put("method", query.method)
                val replyType = if (query.format == Format.BOOL) BrokerReplyType.BOOLEAN else BrokerReplyType.INT
                BrokerCommand(
                    BrokerOp.BINDER_CALL,
                    JSONObject()
                        .put("lookup", BrokerLookup.PEEK_SERVICE.name)
                        .put("service", endpoint.component)
                        .put("pkg", endpoint.pkg)
                        .put("descriptor", endpoint.descriptor)
                        .put("tx", query.tx)
                        .put("replyType", replyType.name)
                )
            }
        }
    }
}

internal suspend fun vendorProbe(request: SystemRequest, record: JSONObject, binding: AppBinding): Any {
    record.put("stage", "contract")
    if (!FirmwareCompatibility.vendorSupported) {
        record.put("status", AccessStatus.UNSUPPORTED.name)
        error("Unsupported firmware")
    }
    record.put("tx", request.code)
    return when {
        request == SystemRequest.DATABASE -> {
            val query = database.queries.single { it.tx == request.code && it.name == "getErrorCode" }
            check(query.selector == "NONE" && query.type == "I")
            record.put("permission", My16Ada.VEHICLE_RW).put("method", query.name)
            val binder = checkedBinder(record, DATABASE_COMPONENT, database.descriptor, binding = binding)
            binder.call(record, database.descriptor, query.tx) { it.readInt() }
        }
        request.id.startsWith("vehicle.") -> {
            val key = request.id.substringAfter('.').substringBefore('.')
            val plan = vehicleServices.getValue(key)
            val query = plan.queries.single {
                it.tx == request.code && (request != SystemRequest.VEHICLE_LIGHT || it.id == request.id)
            }
            record.put("query", query.id)
            if (request != SystemRequest.VEHICLE_LIGHT) record.put("permission", My16Ada.VEHICLE_RW)
            val args = when (request) {
                SystemRequest.CPU -> listOf(0, 0)
                SystemRequest.VEHICLE_LIGHT -> listOf(0)
                else -> emptyList()
            }
            check(query.arg == args.firstOrNull())
            record.put("args", args.toString())
            val binder = checkedBinder(record, plan.component, plan.descriptor, binding = binding)
            binder.call(record, plan.descriptor, query.tx, { data -> args.forEach(data::writeInt) }) { reply ->
                when (query.type) {
                    "Z" -> reply.booleanValue()
                    "I" -> reply.readInt()
                    "[]B" -> {
                        check(request == SystemRequest.CPU && reply.dataAvail() in 4..CPU_MAX_REPLY_BYTES)
                        val start = reply.dataPosition()
                        val length = reply.readInt()
                        require(length == -1 || length in 0..reply.dataAvail())
                        if (length == -1) JSONObject.NULL else {
                            reply.setDataPosition(start)
                            val bytes = requireNotNull(reply.createByteArray())
                            require(bytes.size == length)
                            decodeCpuVersionBytes(bytes) ?: JSONObject.NULL
                        }
                    }
                    else -> error("Unsupported vehicle reply")
                }
            }
        }
        else -> {
            val endpoint = headServices.getValue(request.id.removePrefix("hu."))
            record.put("permission", endpoint.permission)
            val binder = checkedBinder(record, endpoint.component, endpoint.descriptor, endpoint.pkg, binding)
            if (request == SystemRequest.AA_EVENTS) {
                val watch = endpoint.watches.single { it.add == request.code }
                listenerProbe(record, binder, endpoint.descriptor, watch)
                "registered_and_removed"
            } else {
                val query = endpoint.queries.single { it.tx == request.code }
                check(query.args.isEmpty() && query.format in setOf(Format.BOOL, Format.INT))
                record.put("method", query.method)
                binder.call(record, endpoint.descriptor, query.tx) {
                    if (query.format == Format.BOOL) it.booleanValue() else it.readInt()
                }
            }
        }
    }
}

private fun Parcel.booleanValue(): Boolean = when (readInt()) {
    0 -> false
    1 -> true
    else -> error("Invalid boolean reply")
}

private inline fun <T> IBinder.call(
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


private fun listenerProbe(record: JSONObject, binder: IBinder, descriptor: String, watch: Watch) {
    check(watch.ack == Ack.TRUE && watch.remove == 5)
    val possibleReplay = AtomicInteger()
    val otherEvents = AtomicInteger()
    val listener = object : Binder() {
        init {
            attachInterface(null, watch.callback)
        }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (watch.events.none { it.code == code }) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(watch.callback)
            if (code == 1) {
                possibleReplay.incrementAndGet()
            } else {
                otherEvents.incrementAndGet()
            }
            reply?.writeNoException()
            return true
        }
    }
    fun send(tx: Int): Boolean = binder.call(record, descriptor, tx, {
        it.writeStrongBinder(listener)
    }) { it.booleanValue() }

    record.put("removeTx", watch.remove).put("args", watch.callback)
    var failure: Exception? = null
    var rejected = false
    try {
        val accepted = send(watch.add)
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
                val removed = send(watch.remove)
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
}
