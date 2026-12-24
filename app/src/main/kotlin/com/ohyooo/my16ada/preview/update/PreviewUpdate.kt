package com.ohyooo.my16ada.preview.update

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.ohyooo.my16ada.preview.PreviewViewModel
import com.ohyooo.my16ada.preview.UpdateException
import com.ohyooo.my16ada.preview.UpdateInstaller
import com.ohyooo.my16ada.preview.UpdateIssue
import com.ohyooo.my16ada.preview.UpdateOffer
import com.ohyooo.my16ada.preview.UpdateTransport
import com.ohyooo.my16ada.preview.previewOfflineForDeviceTest
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal data class UpdateOfferUi(val versionCode: Int, val ticket: Long)

internal sealed interface UpdateUi {
    val pendingOffer: UpdateOfferUi? get() = when (this) {
        is Offer -> offer
        is Failed -> offer
        else -> null
    }

    val canCheck: Boolean get() = when (this) {
        Idle, Current, PackageUnavailable, is Failed, is Returned -> true
        else -> false
    }

    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data object Current : UpdateUi
    data class Offer(val offer: UpdateOfferUi) : UpdateUi
    data class Downloading(val versionCode: Int, val received: Long, val total: Long?) : UpdateUi
    data class Failed(val issue: UpdateIssue, val status: Int?, val offer: UpdateOfferUi? = null) : UpdateUi
    data class Ready(val versionCode: Int, val size: Long, val ticket: Long, val installerFailed: Boolean = false) : UpdateUi
    data object PackageUnavailable : UpdateUi
    data class Installing(val versionCode: Int? = null, val size: Long? = null) : UpdateUi
    data class Returned(val result: Int?) : UpdateUi
}

internal class PreviewUpdate private constructor(
    private val app: Context,
    private val presentation: PreviewViewModel,
) : ViewModel() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val staged = AtomicReference<File?>()
    private var candidate: UpdateOffer? = null
    private var installerRequest: Int? = null
    private var job: Future<*>? = null
    private var closed = false
    private var restored = false
    private var operation = 0
    private val packageExpiry = Runnable {
        when (state) {
            is UpdateUi.Ready -> discardPackage(UpdateUi.PackageUnavailable)
            is UpdateUi.Installing -> discardPackage(UpdateUi.Returned(null))
            else -> Unit
        }
    }
    private var lastInstallerRequest = FIRST_INSTALLER_REQUEST - 1

    init {
        worker.execute { UpdateInstaller.purgeExpired(app) }
    }

    val state: UpdateUi get() = presentation.state.value.update

    private val installerFileName: String? get() = staged.get()?.name?.takeIf { state is UpdateUi.Installing }

    fun saveInstaller(outState: Bundle) {
        outState.putBoolean(INSTALLER_PENDING, installerRequest != null)
        outState.putString(INSTALLER_FILE, installerFileName)
        outState.putInt(INSTALLER_REQUEST, lastInstallerRequest)
        outState.putBoolean(READY_SAVED, state is UpdateUi.Ready)
    }

    fun restoreInstaller(savedInstanceState: Bundle?) {
        restoreInstaller(
            savedInstanceState?.getBoolean(INSTALLER_PENDING) == true, savedInstanceState?.getString(INSTALLER_FILE),
            savedInstanceState?.getInt(INSTALLER_REQUEST, FIRST_INSTALLER_REQUEST - 1)
                ?: (FIRST_INSTALLER_REQUEST - 1),
            savedInstanceState?.getBoolean(READY_SAVED) == true,
        )
    }

    private fun restoreInstaller(
        pending: Boolean, fileName: String?, lastRequest: Int, readySaved: Boolean,
    ) {
        if (closed) return
        if (restored) {

            when (val current = state) {
                is UpdateUi.Ready -> {
                    val file = restoreFile(staged.get()?.name)
                    if (file == null || readyLifetime(file, current) <= 0L) discardPackage(UpdateUi.PackageUnavailable)
                    else watchPackageExpiry(file)
                }
                is UpdateUi.Installing -> {
                    if (restoreFile(installerFileName) == null) discardPackage(UpdateUi.Returned(null))
                    else expireInstallerIfNeeded()
                }
                else -> Unit
            }
            return
        }
        restored = true
        lastInstallerRequest = lastRequest.coerceAtLeast(FIRST_INSTALLER_REQUEST - 1)

        if (pending) {
            restorePendingInstaller(fileName, UpdateUi.Installing())
        } else {
            display(if (readySaved) UpdateUi.PackageUnavailable else UpdateUi.Idle)
        }
    }

    private fun restoreFile(fileName: String?): File? = if (fileName == null) null else try {
        UpdateInstaller.restoreFile(app, fileName)
    } catch (e: IOException) {
        Log.w(TAG, "Saved install file unavailable", e)
        null
    }

    private fun readyLifetime(file: File, ready: UpdateUi.Ready): Long =
        if (file.isFile && !file.canWrite() && ready.size > 0L && file.length() == ready.size)
            UpdateInstaller.remainingLifetime(file) else 0L

    private fun restorePendingInstaller(fileName: String?, installing: UpdateUi.Installing) {

        installerRequest = lastInstallerRequest.takeIf { it >= FIRST_INSTALLER_REQUEST }
        val file = restoreFile(fileName)
        if (file == null) {
            display(UpdateUi.Returned(null))
            return
        }
        staged.set(file)
        display(installing)
        watchPackageExpiry(file)
        expireInstallerIfNeeded()
    }

    fun dismissOffer(ticket: Long) {
        if (!closed && state.pendingOffer?.ticket == ticket) {
            candidate = null
            display(UpdateUi.Idle)
        }
    }

    private fun display(value: UpdateUi) {
        if (!closed) presentation.presentUpdate(value)
    }

    private fun publish(token: Int, value: UpdateUi, offer: UpdateOffer? = null) {
        main.post {
            if (token != operation || closed) return@post
            candidate = offer
            if (value is UpdateUi.Ready) {
                val remaining = staged.get()?.let(UpdateInstaller::remainingLifetime) ?: 0L
                if (remaining == 0L) {
                    discardPackage(UpdateUi.PackageUnavailable)
                    return@post
                }
                main.postDelayed(packageExpiry, remaining)
            }
            display(value)
        }
    }

    private fun UpdateOffer.forDisplay() = UpdateOfferUi(versionCode, offerTickets.incrementAndGet())

    @Suppress("DEPRECATION")
    fun check() {
        if (closed || previewOfflineForDeviceTest || !state.canCheck) return


        installerRequest = null
        candidate = null
        val token = ++operation
        display(UpdateUi.Checking)
        job = worker.submit {
            try {
                staged.getAndSet(null)?.let { UpdateInstaller.remove(app, it) }
                UpdateInstaller.purgeExpired(app)
                val version = app.packageManager.getPackageInfo(app.packageName, 0).versionCode
                val offer = UpdateTransport.check(version)
                if (offer == null) publish(token, UpdateUi.Current)
                else publish(token, UpdateUi.Offer(offer.forDisplay()), offer)
            } catch (_: PackageManager.NameNotFoundException) {
                publish(token, UpdateUi.Failed(UpdateIssue.VERSION, null))
            } catch (error: Exception) {
                publish(token, failure(error))
            }
        }
    }

    fun download(ticket: Long) {
        if (closed || previewOfflineForDeviceTest || state.pendingOffer?.ticket != ticket) return
        val offer = candidate ?: return
        candidate = null
        val token = ++operation
        display(UpdateUi.Downloading(offer.versionCode, 0L, null))
        job = worker.submit {
            var file: File? = null
            try {
                val destination = try { UpdateInstaller.create(app) } catch (_: IOException) {
                    throw UpdateException(UpdateIssue.STORAGE)
                }
                file = destination
                val size = UpdateTransport.download(offer, destination) { received, total ->
                    publish(token, UpdateUi.Downloading(offer.versionCode, received, total))
                }
                if (!destination.setWritable(false, false)) throw UpdateException(UpdateIssue.STORAGE)
                staged.set(destination)
                file = null
                publish(token, UpdateUi.Ready(offer.versionCode, size, ticket))
            } catch (error: Exception) {
                publish(token, failure(error, offer.forDisplay()), offer)
            } finally {
                file?.let { UpdateInstaller.remove(app, it) }
            }
        }
    }

    @Suppress("DEPRECATION")
    fun openInstaller(activity: Activity, ticket: Long) {
        if (closed || previewOfflineForDeviceTest) return
        val ready = state as? UpdateUi.Ready ?: return
        if (ready.ticket != ticket) return
        val file = staged.get() ?: return discardPackage(UpdateUi.PackageUnavailable)
        val intent = try { UpdateInstaller.intent(activity, file, ready.size) } catch (_: FileNotFoundException) {
            return discardPackage(UpdateUi.PackageUnavailable)
        } catch (e: RuntimeException) {
            Log.w(TAG, "System installer unavailable", e)
            null
        }
        if (intent == null) {
            display(ready.copy(installerFailed = true))
            return
        }
        val request = ++lastInstallerRequest
        installerRequest = request
        display(UpdateUi.Installing(ready.versionCode, ready.size))
        try {
            activity.startActivityForResult(intent, request)
        } catch (e: RuntimeException) {
            Log.w(TAG, "System installer handoff failed", e)
            installerRequest = null
            UpdateInstaller.revokeRead(app, file)
            display(ready.copy(installerFailed = true))
            return
        }
        watchPackageExpiry(file)
    }

    fun installerReturned(requestCode: Int, result: Int) {
        if (closed || installerRequest != requestCode) return
        installerRequest = null
        discardPackage(UpdateUi.Returned(result))
    }

    fun expireInstallerIfNeeded() {
        if ((state is UpdateUi.Installing || state is UpdateUi.Ready) &&
            (staged.get()?.let(UpdateInstaller::remainingLifetime) ?: 0L) == 0L) {
            packageExpiry.run()
        }
    }

    private fun watchPackageExpiry(file: File) {
        val remaining = UpdateInstaller.keepUntilExpiry(app, file)
        main.removeCallbacks(packageExpiry)
        main.postDelayed(packageExpiry, remaining)
    }

    private fun discardPackage(result: UpdateUi) {
        main.removeCallbacks(packageExpiry)
        staged.getAndSet(null)?.let { file -> worker.execute { UpdateInstaller.remove(app, file) } }
        display(result)
    }

    fun close() {
        if (closed) return
        closed = true
        candidate = null
        operation++
        main.removeCallbacksAndMessages(null)
        job?.cancel(true)

        if (installerRequest == null) worker.execute {
            staged.getAndSet(null)?.let { UpdateInstaller.remove(app, it) }
        }
        worker.shutdown()
    }

    override fun onCleared() = close()

    private fun failure(error: Exception, offer: UpdateOfferUi? = null): UpdateUi.Failed {
        val issue = when (error) {
            is UpdateException -> error.issue
            is SocketTimeoutException -> UpdateIssue.TIMEOUT
            is SecurityException -> UpdateIssue.STORAGE
            else -> UpdateIssue.NETWORK
        }

        Log.w(TAG, "Update failed: " + issue.name + " (" + error.javaClass.simpleName + ")")
        return UpdateUi.Failed(issue, (error as? UpdateException)?.status, offer)
    }

    companion object {
        fun obtain(activity: ComponentActivity, presentation: PreviewViewModel): PreviewUpdate {
            val app = activity.applicationContext
            val factory = object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass == PreviewUpdate::class.java)
                    return checkNotNull(modelClass.cast(PreviewUpdate(app, presentation)))
                }
            }
            return ViewModelProvider(activity, factory)[PreviewUpdate::class.java]
        }

        private const val TAG = "CarCenterUpdate"
        private val offerTickets = AtomicLong()
        private const val INSTALLER_PENDING = "installerPending"
        private const val INSTALLER_FILE = "installerStagedFile"
        private const val INSTALLER_REQUEST = "installerRequest"
        private const val READY_SAVED = "updateReadySaved"
        private const val FIRST_INSTALLER_REQUEST = 406
    }
}
