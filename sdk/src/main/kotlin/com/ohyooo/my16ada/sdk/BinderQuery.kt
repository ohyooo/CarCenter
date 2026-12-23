
package com.ohyooo.my16ada.sdk

import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import android.os.SystemClock


internal fun IBinder.transactLogged(owner: String, code: Int, data: Parcel, reply: Parcel) {
    val sink = ReadTrace.listener
    val started = SystemClock.elapsedRealtimeNanos()
    val id = "binder.${owner.substringAfterLast('.')}.$code"
    val request = "tx=$code bytes=${data.dataSize()}"
    sink?.reportDetails(id, ReadTracePhase.START, started, request = request)
    try {
        if (!transact(code, data, reply, 0)) throw RemoteException()
        sink?.reportDetails(id, ReadTracePhase.FINISH, started, DataState.OK,
            request = request, response = "transport=returned bytes=${reply.dataSize()}")
    } catch (error: Exception) {
        sink?.reportDetails(id, ReadTracePhase.FINISH, started, DataState.ERROR,
            request = request, response = error.javaClass.name)
        throw error
    }
}


internal interface BinderQuery {
    val tx: Int

    fun transact(service: IBinder, request: Parcel, reply: Parcel) {
        if (!service.transact(tx, request, reply, 0)) throw RemoteException()
    }
}
