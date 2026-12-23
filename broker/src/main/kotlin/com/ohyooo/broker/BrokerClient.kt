
package com.ohyooo.broker

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Process
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds


public class BrokerClient(private val target: BrokerTarget) {
    private val startup = Mutex()
    private class Instance(val process: java.lang.Process, val address: LocalSocketAddress)
    private var instance: Instance? = null
    private val active = mutableSetOf<LocalSocket>()
    private var closed = false

    private fun start(managed: BrokerTarget.Managed): Instance {
        val name = "rootbroker-${UUID.randomUUID()}"
        require(managed.classpath.startsWith("/") && !managed.classpath.contains('\'')) {
            "Invalid broker classpath"
        }
        require(MAIN_CLASS_PATTERN.matches(managed.mainClass)) { "Invalid broker main class" }
        val command = "export CLASSPATH='${managed.classpath}'; exec /system/bin/app_process /system/bin " +
            "${managed.mainClass} $name ${Process.myUid()} ${managed.idleTimeoutMs} ${managed.requestTimeoutMs}"
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        val child = Instance(process, LocalSocketAddress(name))
        instance = child
        process.outputStream.close()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { Log.d(BROKER_TAG, it.take(512)) }
                }
            } catch (error: IOException) {
                Log.d(BROKER_TAG, "Broker output closed", error)
            }
        }
        return child
    }


    private suspend fun stopChild() {
        val process = instance?.process ?: return
        if (process.exitCode() == null) process.destroy()
        val exited = withTimeoutOrNull(2000.milliseconds) {
            while (process.exitCode() == null) delay(25.milliseconds)
            true
        }
        if (exited != true) throw IOException("Broker did not exit")
        instance = null
    }

    private fun java.lang.Process.exitCode(): Int? = try {
        exitValue()
    } catch (_: IllegalThreadStateException) {
        null
    }

    private fun connect(socketAddress: LocalSocketAddress, timeoutMs: Long): LocalSocket {
        val socket = LocalSocket()
        try {
            socket.connect(socketAddress)
            check(socket.peerCredentials.uid == 0) { "Broker peer is not root" }
            socket.soTimeout = timeoutMs.toInt()
            return socket
        } catch (error: Exception) {
            socket.close()
            throw error
        }
    }


    private suspend fun open(): LocalSocket = startup.withLock {
        check(!closed) { "broker_closed" }
        val socket = when (val mode = target) {
            is BrokerTarget.External -> {
                require(mode.socketName.isNotBlank() && mode.socketName.none(Char::isWhitespace)) {
                    "Invalid external broker socket name"
                }
                connect(LocalSocketAddress(mode.socketName), mode.socketTimeoutMs)
            }
            is BrokerTarget.Managed -> connectManaged(mode)
        }
        socket.also(active::add)
    }

    private suspend fun connectManaged(mode: BrokerTarget.Managed): LocalSocket {
        instance?.let { current ->
            try {
                return connect(current.address, mode.socketTimeoutMs)
            } catch (error: IOException) {
                Log.d(BROKER_TAG, "Broker unavailable, reconnecting", error)
                stopChild()
            }
        }
        try {
            val child = start(mode)
            val end = SystemClock.elapsedRealtime() + mode.startupTimeoutMs
            while (SystemClock.elapsedRealtime() < end) {
                try {
                    return connect(child.address, mode.socketTimeoutMs)
                } catch (error: IOException) {
                    child.process.exitCode()?.let { throw IOException("Broker exited: $it", error) }
                    delay(100.milliseconds)
                }
            }
            throw IOException("Broker startup timed out")
        } catch (failure: Exception) {
            withContext(NonCancellable) { stopChild() }
            throw failure
        }
    }


    public suspend fun send(op: BrokerOp, payload: JSONObject = JSONObject()): JSONObject = withContext(Dispatchers.IO) {
        val requestId = UUID.randomUUID().toString()
        val envelope = JSONObject(payload.toString())
            .put("id", requestId)
            .put("op", op.name)
        val socket = open()
        try {
            currentCoroutineContext().ensureActive()
            val output = DataOutputStream(socket.outputStream)
            output.writeByte(BROKER_PROTOCOL_VERSION)
            writeFrame(output, envelope.toString())
            val result = JSONObject(readFrame(DataInputStream(socket.inputStream)))
            check(
                result.getInt("uid") == 0 &&
                    result.getString("id") == requestId &&
                    result.getString("op") == op.name
            ) { "Broker response mismatch" }
            result
        } finally {
            try {
                socket.close()
            } finally {
                withContext(NonCancellable) { startup.withLock { active.remove(socket) } }
            }
        }
    }


    public suspend fun close(): Unit = withContext(Dispatchers.IO) {
        startup.withLock {
            closed = true
            for (socket in active) {
                try {
                    socket.close()
                } catch (error: IOException) {
                    Log.d(BROKER_TAG, "Broker connection closed", error)
                }
            }
            active.clear()
            stopChild()
        }
    }

    private companion object {
        val MAIN_CLASS_PATTERN = Regex("""^[a-zA-Z0-9._$]+$""")
    }
}
