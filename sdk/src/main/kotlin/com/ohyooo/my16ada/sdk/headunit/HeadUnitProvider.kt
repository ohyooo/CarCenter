
package com.ohyooo.my16ada.sdk.headunit

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import com.ohyooo.my16ada.sdk.DataProvider
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.FirmwareCompatibility
import com.ohyooo.my16ada.sdk.ReadTrace
import com.ohyooo.my16ada.sdk.ReadTraceBus
import com.ohyooo.my16ada.sdk.ReadTracePhase
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.Subscription
import com.ohyooo.my16ada.sdk.audio.AudioLease
import com.ohyooo.my16ada.sdk.locationDenied
import com.ohyooo.my16ada.sdk.reportDetails
import java.util.IdentityHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock


public class HeadUnitProvider(
    private val showLocationDetails: Boolean = false,
    private val revealIdentifiers: Boolean = false,
    private val showMediaText: Boolean = false,
    private val enableAudio: Boolean
) : DataProvider {
    public constructor(showLocationDetails: Boolean = false, revealIdentifiers: Boolean = false,
        showMediaText: Boolean = false) : this(showLocationDetails, revealIdentifiers, showMediaText, true)

    public companion object {

        public fun forFm(): HeadUnitProvider = HeadUnitProvider().apply { fmOnly = true }
    }

    internal var fmOnly = false
        private set

    public val audioConnected: Boolean
        get() = audioLease()?.current?.invoke() == true

    override val id: String = "headunit"
    @Volatile private var active: Session? = null
    private val stateLock = ReentrantLock()

    internal fun audioLease(): AudioLease? = active?.audioLease()
    internal fun auxiliaryLease(): AudioLease? = active?.auxiliaryLease()

    internal fun cameraLink(): VendorLink? = active?.cameraLink()


    public fun requestMainBoardTemperature(): Boolean = requestMainBoardTemperature(ReadTraceBus.trace)

    internal fun requestMainBoardTemperature(trace: ReadTrace?): Boolean = active?.measure(trace) ?: false

    override fun start(context: Context, emit: (List<Reading>) -> Unit): Unit = stateLock.withLock {
        stop()
        val session = Session(context.applicationContext ?: context, emit)
        active = session
        session.start()
    }

    override fun refresh() { active?.refresh() }

    internal fun refreshSystemBefore(
        deadlineElapsedMillis: Long,
        sections: Set<AndroidSection> = emptySet(),
        trace: ReadTrace? = null
    ): Subscription? {
        val session = active
        if (session == null) {
            trace?.report("hu.snapshot.state", ReadTracePhase.NOT_SENT, 0L)
            return null
        }
        return session.refreshSystemBefore(deadlineElapsedMillis, sections, trace)
    }

    internal fun refreshSystem(sections: Set<AndroidSection>): Boolean {
        val session = active ?: return false
        return session.refreshSystem(sections)
    }

    override fun stop(): Unit = stateLock.withLock {
        val previous = active ?: return
        active = null
        previous.stop()
    }

    private class Registration(val suffix: String) {
        @Volatile var registeredAt = 0L
    }

    private class Sample(
        val type: Int, val registration: Registration, val values: FloatArray, var timestamp: Long,
        var accuracy: Int, var observedAt: Long, var receivedAt: Long
    )


    private class SensorSink(@Volatile var owner: Session?) : SensorEventListener {
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        override fun onSensorChanged(event: SensorEvent) { owner?.sample(this, event) }
    }


    private class VendorSink(@Volatile var owner: Session?) {
        fun current() = owner?.current() == true
        fun publish(rows: List<Reading>) { owner?.publish(rows) }
        fun canReadLocation() = owner?.canReadLocation() == true
    }

    private inner class Session(val app: Context, val emit: (List<Reading>) -> Unit) {
        private val coordinator = ScheduledThreadPoolExecutor(1) { r -> Thread(r,"MY16ADA-HeadUnit") }
        private val pending = AtomicBoolean()
        private val latest = IdentityHashMap<Sensor, Sample>()
        private val registrations = IdentityHashMap<Sensor,Registration>()
        private var sensors: SensorManager? = null

        private val location = if (showLocationDetails) AtomicBoolean(true) else null
        private val deniedSignal = AtomicBoolean()
        private val vendor = VendorSink(this)
        private val events = SensorSink(this)
        private val accuracyEvents = SensorSink(if (showLocationDetails) this else null)
        @Volatile private var accuracyThread: HandlerThread? = null
        @Volatile private var links = emptyList<VendorLink>()
        fun current() = active === this
        fun publish(rows: List<Reading>) {
            if (current() && rows.isNotEmpty()) emit(rows)
        }
        private fun invalidateBonds(denied: Boolean) {
            links.forEach { it.invalidateBonds(denied) }
        }

        private val snapshots = SystemSnapshots(app, location, deniedSignal, revealIdentifiers, ::current,
            invalidateBonds = { invalidateBonds(false) },
            invalidatePlayback = { links.forEach { it.invalidatePlayback() } }, enableAudio = enableAudio) { rows ->
            var denied = false
            var resetBonds = false
            var fineDenied = false
            var checkFix = false
            for (row in rows) {
                if (row.state == DataState.OK && row.value == "false" && row.id.startsWith("hu.application.granted.")) {
                    val name = row.id.removePrefix("hu.application.granted.")
                    links.forEach { it.revokePermission(name) }
                    when (name) {
                        Manifest.permission.BLUETOOTH -> denied = true
                        Manifest.permission.ACCESS_FINE_LOCATION -> fineDenied = true
                    }
                } else if (row.isUnconfirmedGpsPermission()) {
                    checkFix = true
                } else if (row.state == DataState.DENIED) {
                    when (row.id) {
                        AndroidSection.BLUETOOTH.stateId, AndroidSection.BLUETOOTH_PROFILES.stateId -> denied = true
                        AndroidSection.GPS.stateId -> checkFix = true
                    }
                }
                if ((row.id == "hu.bt.enabled" && row.value != "true") ||
                    (row.id == "hu.bt.paired" && row.value == null)) resetBonds = true
            }
            if (denied || resetBonds) invalidateBonds(denied)
            if (location != null) {
                if (fineDenied) revokeLocation(denied = true)
                else if (checkFix && location.get()) {

                    try { coordinator.execute { canReadLocation() } } catch (caught: RejectedExecutionException) { ReadTrace.failure(caught) }
                }
            }
            publish(rows)
        }
        private val calls = HftState(app, ::publish)
        fun cameraLink() = links.firstOrNull { it.isCamera }
        fun audioLease() = if (enableAudio) links.firstNotNullOfOrNull { it.audioLease() } else null
        fun auxiliaryLease() = if (enableAudio) links.firstOrNull { it.isUnit }?.auxiliaryLease() else null
        fun measure(trace: ReadTrace?): Boolean {
            if (!current()) return false
            return try {
                coordinator.execute {
                    val unit = if (current()) links.firstOrNull { it.isUnit } else null
                    if (unit == null) trace?.report("hu.unit.8", ReadTracePhase.NOT_SENT, 0L, DataState.UNAVAILABLE)
                    else unit.measure(trace)
                }
                true
            } catch (caught: RejectedExecutionException) {
                ReadTrace.failure(caught)
                false
            }
        }
        fun start() {
            coordinator.executeExistingDelayedTasksAfterShutdownPolicy = false
            coordinator.execute {
                if (!current()) return@execute
                if (fmOnly) {
                    val av = planav()
                    val tuner = Endpoint(av.id, av.group, av.descriptor, av.pkg, av.component, av.permission,
                        emptyList(), av.watches.filter { it.add == 1 })
                    links = VendorLink.all(app, coordinator, vendor::current, vendor::publish, location, deniedSignal,
                        vendor::canReadLocation, plans = listOf(tuner))
                    return@execute
                }
                if (location != null) canReadLocation()
                if (current() && FirmwareCompatibility.vendorSupported) snapshots.observeChanges()
                if (!current()) return@execute
                try {
                    registerSensors()
                } catch (e: RuntimeException) {
                    ReadTrace.failure(e)
                    publish(listOf(Reading("hu.sensors.state","传感器列表","传感器",null,
                        state=if (e is SecurityException) DataState.DENIED else DataState.ERROR,
                        source="SensorManager",detail=e.javaClass.simpleName)))
                }
                if (!current()) return@execute
                links = VendorLink.all(app, coordinator, vendor::current, vendor::publish, location, deniedSignal,
                    vendor::canReadLocation, showMediaText = showMediaText, enableAudio = enableAudio)
                if (current() && FirmwareCompatibility.vendorSupported) calls.start()
            }
            refresh()
        }

        fun refreshSystem(sections: Set<AndroidSection>) = snapshots.refresh(sections)
        fun refreshSystemBefore(deadlineElapsedMillis: Long, sections: Set<AndroidSection>, trace: ReadTrace?) =
            snapshots.refreshSystemBefore(deadlineElapsedMillis, sections, trace)

        fun refresh() {
            if (!current()) return
            if (!fmOnly) snapshots.refresh()
            if (!pending.compareAndSet(false,true)) return
            try {
                coordinator.execute {
                    try {
                        if (!current()) return@execute
                        for (link in links) if (current()) link.refresh()
                    } finally { pending.set(false) }
                }
            } catch (caught: RejectedExecutionException) {
                ReadTrace.failure(caught)
                pending.set(false)
            }
        }

        fun stop() {


            vendor.owner = null
            location?.set(false)
            events.owner = null
            accuracyEvents.owner = null
            calls.retire()
            snapshots.stop()
            synchronized(registrations) { registrations.clear() }
            synchronized(latest) { latest.clear() }
            links.forEach { it.retireListeners() }
            coordinator.execute {
                try {
                    releaseAccuracy()
                    try { sensors?.unregisterListener(events) } catch (caught: RuntimeException) {
                        ReadTrace.failure(caught)

                    }
                    sensors = null
                    snapshots.releaseChanges()
                    for (link in links) {
                        try { link.release() } catch (caught: RuntimeException) {
                            ReadTrace.failure(caught)

                        }
                    }
                } catch (caught: RuntimeException) {
                    ReadTrace.failure(caught)

                } finally {

                    links = emptyList()
                    calls.stop()
                    coordinator.shutdown()
                }
            }
        }



        @IgnorableReturnValue
        fun canReadLocation(): Boolean {
            if (!current() || location?.get() != true) return false
            val granted = try {
                app.checkPermission(Manifest.permission.ACCESS_FINE_LOCATION, Process.myPid(), Process.myUid()) ==
                    PackageManager.PERMISSION_GRANTED
            } catch (caught: RuntimeException) {
                ReadTrace.failure(caught)
                null
            }
            if (granted != true) revokeLocation(denied = granted == false)
            return granted == true && current() && location.get()
        }

        private fun accuracyAllowed() = accuracyEvents.owner === this && canReadLocation()

        private fun accuracyBlockedState() =
            if (location == null || deniedSignal.get()) DataState.DENIED else DataState.ERROR

        private fun revokeLocation(denied: Boolean) {
            val changed = location?.compareAndSet(true, false) ?: return


            if (denied && current() && deniedSignal.compareAndSet(false, true)) emit.locationDenied()
            if (!changed) return
            synchronized(latest) {
                accuracyEvents.owner = null
                latest.values.removeAll { it.type == 65541 }
            }
            snapshots.revokeLocation()

            try {
                coordinator.execute {
                    try {
                        if (!current()) return@execute
                        links.forEach { it.revokeLocation() }
                        if (accuracyThread != null) {
                            val suffixes = synchronized(registrations) {
                                registrations.keys.filter { it.type == 65541 }.mapNotNull { registrations.remove(it)?.suffix }
                            }
                            val state = accuracyBlockedState()
                            val note = if (state == DataState.DENIED) "定位授权失效，已清除精度数据"
                                else "定位授权未确认，已停止精度读取并清除旧值"
                            publish(suffixes.flatMap { sensorStatus(65541, it, state, note) })
                        }
                    } finally { releaseAccuracy() }
                }
            } catch (caught: RejectedExecutionException) {
                ReadTrace.failure(caught)

            }
        }

        private fun releaseAccuracy() {
            val worker = accuracyThread ?: return
            accuracyThread = null
            try { worker.quit() } catch (caught: RuntimeException) {
                ReadTrace.failure(caught)

            }
            try { sensors?.unregisterListener(accuracyEvents) } catch (caught: RuntimeException) {
                ReadTrace.failure(caught)

            }
        }

        private fun registerAccuracy(sm: SensorManager, sensor: Sensor): DataState {
            if (!accuracyAllowed()) return accuracyBlockedState()
            val first = accuracyThread == null
            var registered = false
            try {
                val thread = accuracyThread ?: HandlerThread("MY16ADA-Accuracy").also {
                    it.start()
                    accuracyThread = it
                }
                val handler = Handler(requireNotNull(thread.looper))
                if (!accuracyAllowed()) return accuracyBlockedState()
                registered = sm.registerListener(accuracyEvents,sensor,SensorManager.SENSOR_DELAY_NORMAL,handler)
                return if (registered) DataState.WAITING else DataState.UNAVAILABLE
            } catch (e: SecurityException) {
                ReadTrace.failure(e)
                canReadLocation()
                throw e
            } finally {
                if (first && !registered) releaseAccuracy()
            }
        }

        private fun registerSensors() {
            val sm = app.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            sensors = sm
            val listed = sm?.let { manager ->
                ReadTraceBus.value<List<Sensor>?>(
                    "android.api.SensorManager.getSensorList",
                    state = { if (it == null) DataState.UNAVAILABLE else DataState.OK },
                    classify = { if (it is SecurityException) DataState.DENIED else DataState.ERROR },
                    request = "type=TYPE_ALL(${Sensor.TYPE_ALL})",
                    response = { rows -> rows?.let { "count=${it.size}" } ?: "null" }
                ) { manager.getSensorList(Sensor.TYPE_ALL) }
            }
            val all = listed.orEmpty()
            val result = ArrayList<Reading>()
            val found = HashMap<Int,Int>()
            result += Reading("hu.sensor.count","系统传感器数量","传感器",if (sm == null) null else all.size.toString(),
                state=if (sm == null) DataState.UNAVAILABLE else DataState.OK, source="SensorManager.TYPE_ALL")
            for (sensor in all) {
                if (!current()) return
                val type = sensor.type
                val t = if (FirmwareCompatibility.vendorSupported) HeadUnitDecoder.canonical(type) else type
                val ordinal = found[t] ?: 0
                val suffix = if (ordinal == 0) "" else ".device$ordinal"
                found[t] = ordinal+1
                val delay = sensor.minDelay
                val interval = when {
                    type >= 65536 -> "最短间隔 $delay µs"
                    delay > 0 -> "声明最短事件间隔 $delay µs（不是实测周期）"
                    delay == 0 -> "平台声明随数据变化上报（无固定周期）"
                    else -> "平台未提供固定的最短事件间隔（原值 $delay）"
                }
                result += Reading("hu.sensor.$t.descriptor$suffix",sensor.name,"传感器","type="+type+" · "+sensor.vendor,
                    source="SensorManager.TYPE_ALL",detail="版本 "+sensor.version+"，量程 "+sensor.maximumRange+
                    "，分辨率 "+sensor.resolution+"，声明功耗 "+sensor.power+" mA，"+interval)
                if (type >= 65536 && !FirmwareCompatibility.vendorSupported) {
                    result += Reading("hu.sensor.$t.raw$suffix",sensor.name,"传感器",null,
                        state=DataState.UNSUPPORTED,source="SensorManager.TYPE_ALL",
                        detail="非 MY16ADA 固件，仅显示此私有类型的原始描述符")
                    continue
                }
                val registration = Registration(suffix)
                synchronized(registrations) {
                    if (!current()) return
                    registrations[sensor] = registration
                }
                val status = try {
                    when {
                        !HeadUnitDecoder.supported(t) -> DataState.UNSUPPORTED
                        t == 65541 -> if (sm == null) DataState.UNAVAILABLE else registerAccuracy(sm,sensor)
                        sm?.registerListener(events,sensor,SensorManager.SENSOR_DELAY_NORMAL) == true -> DataState.WAITING
                        else -> DataState.UNAVAILABLE
                    }
                } catch (caught: SecurityException) {
                    ReadTrace.failure(caught)
                    DataState.DENIED
                }
                  catch (caught: RuntimeException) {
                      ReadTrace.failure(caught)
                      DataState.ERROR
                  }
                if (status == DataState.WAITING) registration.registeredAt = SystemClock.elapsedRealtime()
                else synchronized(registrations) { registrations.remove(sensor) }
                result += sensorStatus(t,suffix,status,when(status) {
                    DataState.WAITING -> "已注册，等待首帧"
                    DataState.DENIED -> if (t == 65541) "需开启位置详情并授予精确位置权限" else "缺少读取权限"
                    DataState.UNSUPPORTED -> "仅列出元数据，未审核该类型事件"
                    DataState.ERROR -> if (t == 65541 && location?.get() == false && !deniedSignal.get())
                        "定位授权未确认，未注册精度监听" else "注册失败"
                    else -> "注册失败"
                })
            }
            if (FirmwareCompatibility.vendorSupported) for (t in HeadUnitDecoder.halTypes.keys) {
                if (t !in found) result += sensorStatus(t,"",DataState.UNAVAILABLE,"固件 HAL 有记录，平台未枚举")
            }
            if (!current()) return
            result += defaultLight(sm, listed)
            publish(result)
        }

        private fun defaultLight(manager: SensorManager?, listed: List<Sensor>?): Reading {
            fun result(state: DataState, note: String, present: Boolean? = null) = Reading(
                "hu.sensor.defaultLight", "平台报告默认照度传感器", "传感器", present?.toString(),
                state = state, source = "SensorManager.getDefaultSensor(TYPE_LIGHT)", detail = note,
                valueType = if (present == null) null else "Boolean")
            if (manager == null || listed == null)
                return result(DataState.UNAVAILABLE, "本会话未取得传感器列表，未查询默认项")
            return try {
                var returnedObject = false
                ReadTraceBus.value("android.api.SensorManager.getDefaultSensor",
                    state = { it.state }, classify = { if (it is SecurityException) DataState.DENIED else DataState.ERROR },
                    request = "type=TYPE_LIGHT(${Sensor.TYPE_LIGHT})",
                    response = { "object_present=$returnedObject" }) {
                    val sensor = manager.getDefaultSensor(Sensor.TYPE_LIGHT)
                    returnedObject = sensor != null
                    when {
                        sensor == null -> result(DataState.UNAVAILABLE, "平台未返回默认照度对象，不据此断言无硬件")
                        sensor.type != Sensor.TYPE_LIGHT -> result(DataState.INVALID, "返回对象类型与所请求类型不符")
                        listed.none { it === sensor } -> result(DataState.UNAVAILABLE, "默认对象未能与本次列表核对")
                        else -> result(DataState.CACHED, "平台默认对象与本次列表一致，不表示采样或登记成功", true)
                    }
                }
            } catch (caught: SecurityException) {
                ReadTrace.failure(caught)
                result(DataState.DENIED, "系统拒绝查询默认照度传感器")
            } catch (caught: RuntimeException) {
                ReadTrace.failure(caught)
                result(DataState.ERROR, "默认照度传感器查询失败")
            }
        }

        private fun sensorStatus(t: Int,suffix: String,status: DataState,note: String) =
            HeadUnitDecoder.sensor(t,FloatArray(0)).map { it.copy(id=it.id+suffix,state=status,detail=note) }

        fun sample(listener: SensorSink, event: SensorEvent) {
            val arrival = SystemClock.elapsedRealtime()
            if (!current() || listener.owner !== this) return
            val sensor = event.sensor ?: return
            val registration = synchronized(registrations) { registrations[sensor] } ?: return


            val receivedAt = if (registration.registeredAt > 0L) arrival else 0L
            val type = sensor.type
            if (type >= 65536 && !FirmwareCompatibility.vendorSupported) return
            if ((type == 65541) != (listener === accuracyEvents)) return
            if (type == 65541) {
                if (Thread.currentThread() !== accuracyThread) return
                if (!accuracyAllowed()) return
            }
            val values = event.values
            val observedAt = System.currentTimeMillis()
            synchronized(latest) {
                if (!current() || listener.owner !== this) return


                val sample = latest[sensor]
                if (sample != null && sample.type == type && sample.registration === registration &&
                    values != null && values.size == sample.values.size) {
                    values.copyInto(sample.values)
                    sample.timestamp = event.timestamp
                    sample.accuracy = event.accuracy
                    sample.observedAt = observedAt
                    sample.receivedAt = receivedAt
                    return
                }
                val first = latest.isEmpty()

                latest[sensor] = Sample(type, registration, values?.copyOf() ?: FloatArray(0),
                    event.timestamp, event.accuracy, observedAt, receivedAt)
                if (first) try {
                    coordinator.schedule({ drainSensors() }, 250, TimeUnit.MILLISECONDS)
                } catch (caught: RejectedExecutionException) {
                    ReadTrace.failure(caught)
                    latest.clear()
                }
            }
        }

        private fun drainSensors() {
            val samples = synchronized(latest) { latest.values.toList().also { latest.clear() } }
            if (!current()) return
            val rows = ArrayList<Reading>()
            for (sample in samples) {
                val registeredAt = sample.registration.registeredAt
                val gpsAccuracy = sample.type == 65541
                if (registeredAt == 0L || (gpsAccuracy && !accuracyAllowed())) continue
                val receipt = if (sample.receivedAt > registeredAt)
                    Reading.SensorReceipt(registeredAt, sample.receivedAt) else null
                val accuracy = if (gpsAccuracy) "UNVERIFIED" else sample.accuracy.toString()
                val note = "，事件时标 ${sample.timestamp} ns，" +
                    (if (gpsAccuracy) "未确认精度等级" else "accuracy=$accuracy")
                val readings = HeadUnitDecoder.sensor(sample.type, sample.values)
                ReadTraceBus.trace?.let { sink ->
                    val counts = readings.groupingBy { it.state }.eachCount()
                    val values = if (gpsAccuracy) {

                        val reasons = readings.filter { it.state != DataState.OK }.map { it.detail }.distinct()
                        "components=${sample.values.size}" + if (reasons.isEmpty()) "" else " reason=${reasons.joinToString(",")}"
                    } else readings.joinToString(",") { it.value ?: it.state.name }
                    sink.reportDetails("hu.sensor.${sample.type}", ReadTracePhase.OBSERVED, 0L,
                        counts.keys.singleOrNull(), counts, request = "onSensorChanged(type=${sample.type})",
                        response = "accuracy=$accuracy $values")
                }
                for (row in readings) {
                    val decoded = row.copy(id=row.id + sample.registration.suffix,
                        observedAtMillis=sample.observedAt, detail=row.detail + note)
                    receipt?.attachTo(decoded)
                    rows.add(decoded)
                }
            }
            publish(rows)
        }
    }
}
