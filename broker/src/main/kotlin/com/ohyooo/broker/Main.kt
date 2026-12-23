
package com.ohyooo.broker

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.os.Build
import android.os.Process
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds


public object Main {
    @JvmStatic
    public fun main(args: Array<String>) {
        check(Process.myUid() == 0) { "Broker must run as root (uid 0)" }
        require(args.size >= 2) {
            "Usage: com.ohyooo.broker.Main <socketName> <allowedUid> [idleTimeoutMs] [requestTimeoutMs]"
        }
        val socketName = args[0]
        require(socketName.isNotBlank() && socketName.none(Char::isWhitespace)) { "Invalid socket name" }
        val allowedUid = args[1].toInt()
        require(allowedUid >= 10000) { "allowedUid must be >= 10000" }
        val idleTimeoutMs = args.getOrNull(2)?.toLong() ?: BROKER_DEFAULT_IDLE_TIMEOUT_MS
        require(idleTimeoutMs >= 0L) { "idleTimeoutMs must be >= 0" }
        val requestTimeoutMs = args.getOrNull(3)?.toLong() ?: BROKER_DEFAULT_REQUEST_TIMEOUT_MS
        require(requestTimeoutMs > 0L) { "requestTimeoutMs must be > 0" }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        fun terminateAfter(ms: Long) = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            delay(ms.milliseconds)
            Process.killProcess(Process.myPid())
        }
        val idleEnabled = idleTimeoutMs > 0
        var idleTask = if (idleEnabled) terminateAfter(BROKER_DEFAULT_INITIAL_IDLE_TIMEOUT_MS) else null

        Log.i(
            BROKER_TAG,
            "Runtime ready pid=${Process.myPid()} uid=0 allowedUid=$allowedUid api=${Build.VERSION.SDK_INT}"
        )
        check(checkSystemService("power") != null) { "ServiceManager unavailable" }
        Log.i(BROKER_TAG, "ServiceManager available")

        val server = LocalServerSocket(socketName)
        val capacity = Semaphore(BROKER_DEFAULT_PARALLELISM)
        try {
            while (true) {
                val socket = server.accept()
                if (socket.peerCredentials.uid != allowedUid || !capacity.tryAcquire()) {
                    closeSocket(socket)
                    continue
                }
                idleTask?.cancel()
                if (idleEnabled) idleTask = terminateAfter(idleTimeoutMs)
                val deadline = terminateAfter(requestTimeoutMs)
                scope.launch(Dispatchers.IO) {
                    try {
                        val input = DataInputStream(socket.inputStream)
                        val version = input.read()
                        require(version == BROKER_PROTOCOL_VERSION) { "Unsupported protocol version: $version" }
                        val request = JSONObject(readFrame(input))
                        val result = dispatchBrokerRequest(request)
                        writeFrame(DataOutputStream(socket.outputStream), result.toString())
                    } catch (error: Exception) {
                        Log.e(BROKER_TAG, "Broker request failed", error)
                    } finally {
                        deadline.cancel()
                        closeSocket(socket)
                        capacity.release()
                    }
                }
            }
        } finally {
            scope.cancel()
            server.close()
        }
    }

    private fun closeSocket(socket: LocalSocket) {
        try {
            socket.close()
        } catch (error: IOException) {
            Log.d(BROKER_TAG, "Broker socket closed", error)
        }
    }
}
