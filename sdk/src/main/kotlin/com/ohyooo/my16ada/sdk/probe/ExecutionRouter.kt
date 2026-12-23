
package com.ohyooo.my16ada.sdk.probe

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import com.ohyooo.broker.BROKER_DEFAULT_PARALLELISM
import com.ohyooo.broker.BrokerClient
import com.ohyooo.broker.BrokerTarget
import com.ohyooo.my16ada.sdk.AccessStatus
import com.ohyooo.my16ada.sdk.ExecutionRoute
import com.ohyooo.my16ada.sdk.SystemExecutor
import com.ohyooo.my16ada.sdk.SystemRequest
import com.ohyooo.my16ada.sdk.SystemResult
import java.io.IOException
import java.util.concurrent.TimeoutException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.time.Duration.Companion.milliseconds


public class ExecutionRouter(context: Context) : SystemExecutor {
    private val app = context.applicationContext ?: context
    private val configLock = ReentrantLock()
    private val lifecycle = Mutex()
    private val managed = BrokerTarget.Managed(app.applicationInfo.sourceDir)
    private var target: BrokerTarget = managed
    @Volatile private var client: BrokerClient? = null
    private var connected: BrokerClient? = null


    public fun setExternalBroker(socketName: String?): Unit = configLock.withLock {
        val name = socketName?.takeIf(String::isNotBlank)
        if (name == (target as? BrokerTarget.External)?.socketName) return
        target = name?.let { BrokerTarget.External(it) } ?: managed
        if (client != null) replaceClient(BrokerClient(target))
    }

    public override fun setRootEnabled(value: Boolean): Unit = configLock.withLock {
        if (value != (client != null)) replaceClient(if (value) BrokerClient(target) else null)
    }

    private fun replaceClient(next: BrokerClient?) {
        client = next
        calls.launch {
            try {
                reconcile()
            } catch (failure: IOException) {
                Log.w("ExecutionRouter", "Broker shutdown incomplete", failure)
            }
        }
    }


    private suspend fun reconcile() = lifecycle.withLock {
        if (connected !== client) {
            connected?.close()
            connected = client
        }
    }

    public override suspend fun execute(request: SystemRequest): SystemResult = route(request, null)


    public suspend fun read(request: SystemRequest, root: Boolean): SystemResult = route(request, root)

    private suspend fun route(request: SystemRequest, root: Boolean?): SystemResult {
        val start = SystemClock.elapsedRealtime()
        val file = request == SystemRequest.INIT_MOUNTS
        val broker = client
        var route = if (file) ExecutionRoute.APP_FILE else ExecutionRoute.APP_BINDER
        val record = try {
            val direct = if (root == true || (root == null && file)) null else bounded(appSlots, 6000) {
                val permission = request.permission
                if (root == null && broker != null && permission != null &&
                    app.checkCallingOrSelfPermission(permission) == PackageManager.PERMISSION_DENIED
                ) null
                else probeApp(request, app)
            }
            direct ?: run {
                route = if (file) ExecutionRoute.ROOT_FILE else ExecutionRoute.ROOT_BINDER
                check(broker != null && broker === client) { "su_disabled" }
                bounded(rootSlots, 17000) {
                    reconcile()
                    probeViaBroker(request, broker) {
                        check(broker === client) { "su_disabled" }
                    }
                }.also { check(broker === client) { "su_disabled" } }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            JSONObject()
                .put("request", request.name)
                .put("interface", request.id)
                .put("stage", "route")
                .put("status", AccessStatus.UNKNOWN.name)
                .put("exception", error.javaClass.name)
                .put("reason", error.message ?: error.javaClass.simpleName)
        }
        record.put("elapsedMs", SystemClock.elapsedRealtime() - start)
        return SystemResult(route, AccessStatus.valueOf(record.getString("status")), record.toString())
    }

    private companion object {
        val calls = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val appSlots = Semaphore(4)
        val rootSlots = Semaphore(BROKER_DEFAULT_PARALLELISM)


        suspend fun <T> bounded(slots: Semaphore, limit: Long, block: suspend () -> T): T {
            currentCoroutineContext().ensureActive()
            val call = calls.async { slots.withPermit { block() } }
            try {
                return withTimeout(limit.milliseconds) { call.await() }
            } catch (expired: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                throw TimeoutException("Binder timeout after $limit ms")
            } finally {
                call.cancel()
            }
        }
    }
}
