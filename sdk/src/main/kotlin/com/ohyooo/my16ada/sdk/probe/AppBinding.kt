
package com.ohyooo.my16ada.sdk.probe

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.util.concurrent.TimeoutException
import kotlin.time.Duration.Companion.milliseconds

internal class AppBinding(private val app: Context) : ServiceConnection, Closeable {
    private val ready = CompletableDeferred<IBinder>()
    @Volatile private var target: ComponentName? = null

    suspend fun connect(pkg: String, name: String, descriptor: String): IBinder {
        check(Looper.myLooper() != Looper.getMainLooper())
        val component = ComponentName(pkg, name)
        val info = app.packageManager.getServiceInfo(component, 0)
        val systemFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
        check(
            info.applicationInfo.flags and systemFlags != 0 &&
                info.enabled && info.applicationInfo.enabled && info.exported &&
                info.packageName == pkg && info.name == name
        ) { "Unexpected service configuration" }
        info.permission?.takeIf { it.isNotBlank() }?.let {
            if (app.checkCallingOrSelfPermission(it) != PackageManager.PERMISSION_GRANTED) {
                throw SecurityException("未授予 $it")
            }
        }
        currentCoroutineContext().ensureActive()
        target = component
        check(app.bindService(Intent(descriptor).setComponent(component), this, 0)) {
            "Service binding unavailable"
        }
        return withTimeoutOrNull(2500.milliseconds) { ready.await() }
            ?: throw TimeoutException("Service binding timed out")
    }

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        if (target == name) ready.complete(service)
        else ready.completeExceptionally(IllegalStateException("Unexpected service"))
    }

    override fun onServiceDisconnected(name: ComponentName) {
        ready.completeExceptionally(IllegalStateException("Service disconnected"))
    }

    override fun close() {
        if (target != null) {
            target = null
            app.unbindService(this)
        }
    }
}
