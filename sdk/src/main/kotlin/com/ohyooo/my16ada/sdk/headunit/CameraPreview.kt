
package com.ohyooo.my16ada.sdk.headunit

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import com.ohyooo.my16ada.sdk.My16Ada.PreviewState
import com.ohyooo.my16ada.sdk.My16Ada.RearView
import com.ohyooo.my16ada.sdk.ReadTrace
import com.ohyooo.my16ada.sdk.ReadTraceBus
import com.ohyooo.my16ada.sdk.ReadTracePhase
import com.ohyooo.my16ada.sdk.Subscription
import com.ohyooo.my16ada.sdk.transactLogged
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

internal class CameraPreview(
    private val app: Context,
    private val target: View,
    private val source: Int,
    private val connected: () -> Boolean?,
    private val allowed: (monitoring: Boolean) -> Boolean,
    private val cameraIdle: () -> Boolean,
    private val supply: ((Boolean) -> Boolean)?,
    private val setView: ((RearView) -> Boolean)?,
    private val report: (CameraPreview, PreviewState?) -> Unit
) : TextureView.SurfaceTextureListener, SurfaceHolder.Callback, ServiceConnection, Subscription {
    private val av = planav()
    private val component = ComponentName(av.pkg, av.component)
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("MY16ADA-Camera")
    private val worker = Handler(thread.apply { start() }.looper)
    private val timeout = Runnable {
        finish(if (blackSamples >= 3) PreviewState.BLACK_FRAMES else PreviewState.NO_SIGNAL)
    }
    private var visibleSamples = 0
    private var blackSamples = 0
    private var nextSample = 0L
    private var nextSummary = 0L
    private var registered = false

    @Volatile private var input: Boolean? = null
    private var waitingForInput = false
    private val listener = object : Binder() {
        private val descriptor = "com.mitsubishielectric.ada.appservice.avapservice.IVideoFuncCallback"

        init { attachInterface(null, descriptor) }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != 1) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(descriptor)
            val type = data.number()
            val status = data.number()
            if (type == source && input != null && !stopped && data.dataAvail() == 0) {
                input = status == 1
                if (status == 1) worker.post(::inputLocked)
            }
            reply?.writeNoException()
            return true
        }
    }
    private var bound = false

    @Volatile
    private var playing = false
    @Volatile private var stopped = false
    @Volatile private var firstBuffer = false
    @Volatile private var lastFrame = 0L


    private var remote: IBinder? = null
    private var opened = false
    private var powered = false
    private var camera: Camera? = null

    private val texture = target as? TextureView
    private val holder = (target as? SurfaceView)?.holder

    private val revealOnInput = holder != null && target.visibility == View.INVISIBLE
    private var inputReady = false
    private var display: Surface? = null
    private var generation = 0
    private lateinit var openVehicle: Method

    private lateinit var getGenerationId: Method

    fun start() {
        main.postDelayed(timeout, 8000)
        texture?.surfaceTextureListener = this
        holder?.addCallback(this)
        if (revealOnInput) {

            target.addOnAttachStateChangeListener(attachment)
            if (target.windowToken != null) bind()
        } else if (texture?.isAvailable == true || holder?.surface?.isValid == true) bind()
    }

    private val attachment = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = bind()
        override fun onViewDetachedFromWindow(view: View) = cancel()
    }


    private fun attachDisplay(holder: SurfaceHolder) {
        if (stopped || !inputReady || display != null) return
        val surface = holder.surface
        val frame = holder.surfaceFrame
        if (!surface.isValid || frame.isEmpty) return
        generation = generationOf(surface) ?: return
        display = surface
        ReadTraceBus.report("camera.preview.ready", ReadTracePhase.OBSERVED, 0L,
            response = "size=${frame.width()}x${frame.height()}")
        worker.post { startCamera(null) }
    }

    private fun generationOf(surface: Surface): Int? = try {
        getGenerationId.invoke(surface) as Int
    } catch (e: Exception) {
        failed(e)
        null
    }


    private fun sameDisplay(event: String? = null): Boolean {
        val surface = holder?.surface ?: return true
        val valid = surface.isValid
        val sameWrapper = surface === display
        val sameGeneration = sameWrapper && generationOf(surface) == generation
        val current = valid && sameGeneration
        if (event != null || !current) {
            ReadTraceBus.report("camera.preview.${event ?: "invalid"}", ReadTracePhase.OBSERVED, 0L,
                response = "valid=$valid sameWrapper=$sameWrapper sameGeneration=$sameGeneration")
        }
        return current
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        bind()
        attachDisplay(holder)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        ReadTraceBus.report("camera.preview.changed", ReadTracePhase.OBSERVED, 0L,
            response = "size=${width}x$height format=$format")
        if (display != null && !sameDisplay()) cancel()
        else attachDisplay(holder)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        ReadTraceBus.report("camera.preview.destroyed", ReadTracePhase.OBSERVED, 0L,
            response = "valid=${holder.surface.isValid} hadTarget=${display != null}")
        cancel()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) = bind()

    private fun bind() {
        if (stopped || bound) return
        if (texture != null && !target.isHardwareAccelerated) return finish(PreviewState.UNAVAILABLE)
        if (!app.allows(Manifest.permission.CAMERA)) return finish(PreviewState.DENIED)
        try {


            openVehicle = Camera::class.java.getMethod("openVehicle")
            if (holder != null) getGenerationId = Surface::class.java.getMethod("getGenerationId")
            val service = app.packageManager.getServiceInfo(component, 0)
            val system = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            if (!service.exported || !service.enabled || !service.applicationInfo.enabled ||
                service.applicationInfo.flags and system == 0) return finish(PreviewState.UNAVAILABLE)
            bound = app.bindService(Intent(av.descriptor).setComponent(component), this, 0)
            if (!bound) finish(PreviewState.UNAVAILABLE)
        } catch (e: Exception) {
            failed(e)
        }
    }

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        if (holder == null && texture?.surfaceTexture == null) return cancel()
        if (stopped || name != component) return
        worker.post {
            if (stopped || remote != null) return@post
            try {
                check(service.interfaceDescriptor == av.descriptor)
                remote = service
                when (connected()) {
                    null -> return@post finish(PreviewState.UNAVAILABLE)
                    false -> return@post finish(PreviewState.DISCONNECTED)
                    true -> Unit
                }
                if (!allowed(false)) return@post finish(PreviewState.BUSY)
                if (route(201) != 0) return@post finish(PreviewState.VIDEO_BUSY)
                if (stopped) return@post
                if (supply != null) {
                    powered = supply.invoke(true)
                    if (!powered) return@post finish(PreviewState.UNAVAILABLE)
                    if (stopped || !allowed(false) || route(201) != 0) return@post finish(PreviewState.BUSY)
                }

                registered = route(160) == 1
                if (!registered) return@post finish(PreviewState.UNAVAILABLE)
                if (stopped) return@post
                if (!allowed(false) || route(201) != 0) return@post finish(PreviewState.BUSY)
                if (stopped) return@post
                input = false
                opened = route(42) == 1
                if (!opened || route(201) != source || !allowed(false)) return@post finish(PreviewState.BUSY)
                if (stopped) return@post
                waitingForInput = true
                worker.postDelayed({
                    if (!stopped && waitingForInput) finish(PreviewState.NO_INPUT)
                }, 3500)
                worker.postDelayed(::monitor, 100)
            } catch (e: Exception) {
                failed(e)
            }
        }
    }


    private fun inputLocked() {
        if (stopped || !waitingForInput || input != true) return
        waitingForInput = false
        main.post {
            if (stopped) return@post
            if (input != true) return@post finish(PreviewState.NO_INPUT)
            if (holder != null) {
                inputReady = true
                if (revealOnInput) target.visibility = View.VISIBLE
                attachDisplay(holder)
            } else {
                val surface = texture?.surfaceTexture ?: return@post cancel()
                worker.post { startCamera(surface) }
            }
        }
    }

    private fun startCamera(surface: SurfaceTexture?) {
        if (stopped) return
        try {
            if (input != true) return finish(PreviewState.NO_INPUT)
            if (!allowed(false) || route(201) != source) return finish(PreviewState.BUSY)
            if (stopped) return
            if (!sameDisplay()) return cancel()
            val device = openVehicle.invoke(null) as Camera
            camera = device
            if (stopped) return
            device.setErrorCallback { code, _ ->

                if (!stopped) {
                    ReadTraceBus.report("camera.preview.error", ReadTracePhase.OBSERVED, 0L,
                        response = "code=$code")
                    finish(PreviewState.UNAVAILABLE)
                }
            }
            if (holder != null) {
                if (!sameDisplay("binding")) return cancel()
                device.setPreviewDisplay(holder)
                if (stopped) return
                if (!sameDisplay("bound")) return cancel()
                val size = device.parameters.previewSize
                ReadTraceBus.report("camera.preview.parameters", ReadTracePhase.OBSERVED, 0L,
                    response = "previewSize=${size.width}x${size.height}")
                device.setPreviewCallback { data, _ ->
                    if (!stopped && data != null && data.size >= size.width * size.height) {
                        val now = SystemClock.elapsedRealtime()
                        lastFrame = now
                        if (now >= nextSample) {
                            nextSample = now + 300

                            var sum = 0L
                            var squares = 0L
                            for (row in 0 until 18) {
                                val offset = (2 * row + 1) * size.height / 36 * size.width
                                for (col in 0 until 32) {
                                    val index = offset + (2 * col + 1) * size.width / 64
                                    val y = data[index].toInt() and 255
                                    sum += y
                                    squares += y * y
                                }
                            }
                            val count = 32 * 18
                            val visible = sum >= 30 * count && squares * count - sum * sum >= 64L * count * count
                            if (now >= nextSummary) {
                                nextSummary = now + 2000
                                val variance = (squares * count - sum * sum) / (count * count)
                                ReadTraceBus.report(
                                    "camera.preview.luma", ReadTracePhase.OBSERVED, 0L,
                                    response = "size=${size.width}x${size.height} mean=${sum / count} variance=$variance"
                                )
                            }
                            main.post { sampled(visible) }
                        }
                    }
                }
            } else {
                device.setOneShotPreviewCallback { data, _ -> firstBuffer = data != null && data.isNotEmpty() }
                device.setPreviewTexture(surface)
            }
            if (stopped) return
            if (!allowed(false) || route(201) != source) return finish(PreviewState.BUSY)
            if (input != true) return finish(PreviewState.NO_INPUT)
            if (stopped) return
            if (!sameDisplay("starting")) return cancel()
            device.startPreview()
            if (!stopped && !sameDisplay("started")) cancel()
        } catch (e: Exception) {
            failed(e)
        }
    }

    fun requestRearView(view: RearView, onAccepted: (Boolean) -> Unit) {
        val send = setView ?: return onAccepted(false)
        val queued = worker.post {
            val accepted = try {
                !stopped && playing && input == true && route(201) == source &&
                    allowed(false) && sameDisplay() && !stopped && send(view)
            } catch (_: Exception) {
                false
            }
            main.post { if (!stopped) onAccepted(accepted) }
        }
        if (!queued) onAccepted(false)
    }

    private fun monitor() {
        if (stopped) return
        try {
            if (!allowed(true) || route(201) != source) return finish(PreviewState.BUSY)
            if (stopped) return
            if (!waitingForInput && input != true) return finish(PreviewState.NO_INPUT)
            if (camera != null && !sameDisplay()) return cancel()
            val frame = lastFrame
            if (frame != 0L && SystemClock.elapsedRealtime() - frame > 2000) return finish(PreviewState.NO_SIGNAL)
            worker.postDelayed(::monitor, if (waitingForInput) 100 else 250)
        } catch (e: Exception) {
            failed(e)
        }
    }


    private fun route(code: Int): Int {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(av.descriptor)
            when (code) {
                42, 44 -> data.writeInt(source)
                160, 161 -> data.writeStrongBinder(listener)
                201 -> Unit
                else -> error("Unknown video request")
            }
            checkNotNull(remote).transactLogged(av.descriptor, code, data, reply)
            reply.need(4)
            reply.readException()
            val result = reply.number()
            require(reply.dataAvail() == 0)
            return result
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
        if (stopped) return
        if (!firstBuffer) return
        lastFrame = SystemClock.elapsedRealtime()
        if (!playing && lastFrame >= nextSample) {
            nextSample = lastFrame + 300
            val sample = texture?.getBitmap(32, 18) ?: return
            val pixels = IntArray(32 * 18)
            sample.getPixels(pixels, 0, 32, 0, 0, 32, 18)
            sample.recycle()
            sampled(pixels.count { (it and 0xf0f0f0) != 0 } >= 4)
        }
    }

    private fun sampled(visible: Boolean) {
        if (stopped) return
        if (!visible) {
            visibleSamples = 0
            blackSamples++
            if (playing && blackSamples >= 10) finish(PreviewState.BLACK_FRAMES)
            return
        }
        blackSamples = 0
        if (playing) return
        visibleSamples++
        if (holder != null && visibleSamples < 3) return
        if (input != true) return finish(PreviewState.NO_INPUT)
        if (!sameDisplay("sampled")) return cancel()
        playing = true
        main.removeCallbacks(timeout)
        report(this, PreviewState.PLAYING)
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit
    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        cancel()
        return true
    }

    override fun onServiceDisconnected(name: ComponentName) = finish(PreviewState.UNAVAILABLE)
    override fun cancel() = finish(null)

    private fun failed(error: Exception) {
        val cause = (error as? InvocationTargetException)?.targetException as? Exception ?: error
        ReadTrace.failure(cause)
        finish(if (cause is SecurityException) PreviewState.DENIED else PreviewState.UNAVAILABLE)
    }

    private fun finish(reason: PreviewState?) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { finish(reason) }
            return
        }
        if (stopped) return
        stopped = true
        main.removeCallbacks(timeout)
        if (revealOnInput) target.removeOnAttachStateChangeListener(attachment)
        holder?.removeCallback(this)
        if (texture?.surfaceTextureListener === this) texture.surfaceTextureListener = null
        worker.post {
            var result = reason
            try {
                camera?.let {

                    try {
                        try {
                            it.setPreviewCallback(null)
                        } finally {
                            it.stopPreview()
                        }
                    } finally {
                        it.release()
                    }
                }
            } catch (e: RuntimeException) {
                ReadTrace.failure(e)
                result = PreviewState.RELEASE_FAILED
            }
            try {
                if (opened && route(201) == source && cameraIdle() && route(44) != 1)
                    result = PreviewState.RELEASE_FAILED
            } catch (e: Exception) {
                ReadTrace.failure(e)
                result = PreviewState.RELEASE_FAILED
            }
            try {
                if (powered && cameraIdle() && route(201) == 0 && supply?.invoke(false) != true)
                    result = PreviewState.RELEASE_FAILED
            } catch (e: Exception) {
                ReadTrace.failure(e)
                result = PreviewState.RELEASE_FAILED
            }
            try {
                if (registered && route(161) != 1) result = PreviewState.RELEASE_FAILED
            } catch (e: Exception) {
                ReadTrace.failure(e)
                result = PreviewState.RELEASE_FAILED
            }
            thread.quit()
            main.post {
                if (bound) app.unbindService(this)
                report(this, result)
            }
        }
    }
}
