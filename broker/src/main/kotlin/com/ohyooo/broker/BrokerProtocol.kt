
package com.ohyooo.broker

import android.os.SystemClock
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream

public const val BROKER_PROTOCOL_VERSION: Int = 3
public const val BROKER_DEFAULT_MAIN_CLASS: String = "com.ohyooo.broker.Main"
public const val BROKER_DEFAULT_PARALLELISM: Int = 4
public const val BROKER_DEFAULT_STARTUP_TIMEOUT_MS: Long = 10_000L
public const val BROKER_DEFAULT_SOCKET_TIMEOUT_MS: Long = 6_000L
public const val BROKER_DEFAULT_INITIAL_IDLE_TIMEOUT_MS: Long = 15_000L
public const val BROKER_DEFAULT_IDLE_TIMEOUT_MS: Long = 60_000L
public const val BROKER_DEFAULT_REQUEST_TIMEOUT_MS: Long = 5_000L

internal const val BROKER_TAG: String = "RootBroker"
private const val MAX_FRAME_BYTES: Int = 1_048_576


public enum class BrokerOp {
    PING,
    REFLECT_CALL,
    BINDER_CALL,
    READ_FILE_COUNT,
    LISTENER_PROBE
}


public enum class BrokerLookup {
    SYSTEM_SERVICE,
    PEEK_SERVICE
}


public enum class BrokerReplyType {
    BOOLEAN,
    INT,
    BYTE_ARRAY
}


public sealed class BrokerTarget {

    public class Managed(
        public val classpath: String,
        public val mainClass: String = BROKER_DEFAULT_MAIN_CLASS,
        public val startupTimeoutMs: Long = BROKER_DEFAULT_STARTUP_TIMEOUT_MS,
        public val socketTimeoutMs: Long = BROKER_DEFAULT_SOCKET_TIMEOUT_MS,
        public val idleTimeoutMs: Long = BROKER_DEFAULT_IDLE_TIMEOUT_MS,
        public val requestTimeoutMs: Long = BROKER_DEFAULT_REQUEST_TIMEOUT_MS
    ) : BrokerTarget()


    public class External(
        public val socketName: String,
        public val socketTimeoutMs: Long = BROKER_DEFAULT_SOCKET_TIMEOUT_MS
    ) : BrokerTarget()
}

internal fun writeFrame(output: DataOutputStream, text: String) {
    val bytes = text.toByteArray(Charsets.UTF_8)
    require(bytes.size <= MAX_FRAME_BYTES) { "Broker frame too large: ${bytes.size}" }
    output.writeInt(bytes.size)
    output.write(bytes)
    output.flush()
}

internal fun readFrame(input: DataInputStream): String {
    val size = input.readInt()
    require(size in 1..MAX_FRAME_BYTES) { "Invalid broker frame size: $size" }
    val bytes = ByteArray(size)
    input.readFully(bytes)
    return String(bytes, Charsets.UTF_8)
}

internal inline fun <T> JSONObject.measure(stage: String, block: () -> T): T {
    put("stage", stage)
    val start = SystemClock.elapsedRealtime()
    try {
        return block()
    } finally {
        put("${stage}Ms", SystemClock.elapsedRealtime() - start)
    }
}
