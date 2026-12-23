package com.ohyooo.my16ada.preview

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicReference

internal class PreviewUpdate(private val activity: Activity, private val changed: () -> Unit) {
    private val app = activity.applicationContext ?: activity
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val staged = AtomicReference<File?>()
    private var job: Future<*>? = null
    private var closed = false
    private var operation = 0

    sealed interface State {
        val pendingOffer: UpdateOffer? get() = when (this) {
            is Offer -> offer
            is Failed -> offer
            else -> null
        }

        data object Idle : State
        data object Checking : State
        data object Current : State
        data class Offer(val offer: UpdateOffer) : State
        data class Downloading(val offer: UpdateOffer, val received: Long, val total: Long?) : State
        data class Failed(val issue: UpdateIssue, val status: Int?, val offer: UpdateOffer? = null) : State
        data class Ready(val offer: UpdateOffer, val file: File, val size: Long, val installerFailed: Boolean = false) : State
        data class Installing(val ready: Ready) : State
        data class Returned(val result: Int?) : State
    }

    var state: State = State.Idle
        private set

    val pendingOffer: UpdateOffer? get() = state.pendingOffer

    val installerFileName: String? get() = (state as? State.Installing)?.ready?.file?.name
        ?: staged.get()?.name?.takeIf { state is State.Returned }

    fun restoreUnconfirmed(fileName: String?) {
        state = State.Returned(null)
        if (fileName != null) {
            try { staged.set(UpdateInstaller.restoreFile(app, fileName)) }
            catch (e: IOException) { Log.w(TAG, "Saved install file unavailable", e) }
        }
    }

    fun skipStartupOffer(offer: UpdateOffer) {
        if ((state as? State.Offer)?.offer === offer) display(State.Idle)
    }

    private fun display(value: State) {
        if (closed) return
        state = value
        changed()
    }

    private fun publish(token: Int, value: State) {
        main.post { if (token == operation) display(value) }
    }

    @Suppress("DEPRECATION")
    fun check() {
        if (closed || previewOfflineForDeviceTest || (state != State.Idle && state != State.Current &&
            state !is State.Failed && state !is State.Returned)) return
        val token = ++operation
        display(State.Checking)
        job = worker.submit {
            val result = try {
                staged.getAndSet(null)?.let { UpdateInstaller.remove(app, it) }
                UpdateInstaller.purgeExpired(app)
                val version = app.packageManager.getPackageInfo(app.packageName, 0).versionCode
                UpdateTransport.check(version)?.let { State.Offer(it) } ?: State.Current
            } catch (_: PackageManager.NameNotFoundException) {
                State.Failed(UpdateIssue.VERSION, null)
            } catch (error: Exception) {
                failure(error)
            }
            publish(token, result)
        }
    }

    fun download(offer: UpdateOffer) {
        if (closed || previewOfflineForDeviceTest || pendingOffer !== offer) return
        val token = ++operation
        display(State.Downloading(offer, 0L, null))
        job = worker.submit {
            var file: File? = null
            try {
                val destination = try { UpdateInstaller.create(app) } catch (_: IOException) {
                    throw UpdateException(UpdateIssue.STORAGE)
                }
                file = destination
                val size = UpdateTransport.download(offer, destination) { received, total ->
                    publish(token, State.Downloading(offer, received, total))
                }
                if (!destination.setWritable(false, false)) throw UpdateException(UpdateIssue.STORAGE)
                staged.set(destination)
                file = null
                publish(token, State.Ready(offer, destination, size))
            } catch (error: Exception) {
                publish(token, failure(error, offer))
            } finally {
                file?.let { UpdateInstaller.remove(app, it) }
            }
        }
    }

    @Suppress("DEPRECATION")
    fun openInstaller() {
        if (previewOfflineForDeviceTest) return
        val ready = state as? State.Ready ?: return
        val intent = try { UpdateInstaller.intent(activity, ready.file, ready.size) } catch (e: RuntimeException) {
            Log.w(TAG, "System installer unavailable", e)
            null
        }
        if (intent == null) {
            display(ready.copy(installerFailed = true))
            return
        }
        display(State.Installing(ready))
        try {
            activity.startActivityForResult(intent, REQUEST_INSTALLER)
        } catch (e: RuntimeException) {
            Log.w(TAG, "System installer handoff failed", e)
            UpdateInstaller.revokeRead(app, ready.file)
            display(ready.copy(installerFailed = true))
        }
    }

    fun installerReturned(result: Int) {
        if (state !is State.Installing && state !is State.Returned) return
        staged.getAndSet(null)?.let { file -> worker.execute { UpdateInstaller.remove(app, file) } }
        display(State.Returned(result))
    }

    fun close() {
        if (closed) return
        closed = true
        operation++
        main.removeCallbacksAndMessages(null)
        job?.cancel(true)

        if (state !is State.Installing) worker.execute {
            staged.getAndSet(null)?.let { UpdateInstaller.remove(app, it) }
        }
        worker.shutdown()
    }

    private fun failure(error: Exception, offer: UpdateOffer? = null): State.Failed {
        val issue = when (error) {
            is UpdateException -> error.issue
            is SocketTimeoutException -> UpdateIssue.TIMEOUT
            is SecurityException -> UpdateIssue.STORAGE
            else -> UpdateIssue.NETWORK
        }

        Log.w(TAG, "Update failed: " + issue.name + " (" + error.javaClass.simpleName + ")")
        return State.Failed(issue, (error as? UpdateException)?.status, offer)
    }

    companion object {
        private const val TAG = "CarCenterUpdate"
        const val REQUEST_INSTALLER = 406
    }
}
