
package com.ohyooo.my16ada.sdk.vehicle

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.RemoteException
import android.os.SystemClock
import com.ohyooo.my16ada.sdk.DataProvider
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.FirmwareCompatibility
import com.ohyooo.my16ada.sdk.My16Ada.TurnSignal
import com.ohyooo.my16ada.sdk.ReadTrace
import com.ohyooo.my16ada.sdk.ReadTraceBus
import com.ohyooo.my16ada.sdk.ReadTracePhase
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.audio.AudioLease
import com.ohyooo.my16ada.sdk.audio.DabLease
import com.ohyooo.my16ada.sdk.honda.hondaPlans
import com.ohyooo.my16ada.sdk.locationDenied
import com.ohyooo.my16ada.sdk.transactLogged
import com.ohyooo.my16ada.sdk.reportDetails
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit


public class VehicleProvider(
    private val revealIdentifiers: Boolean = false,
    private val showLocationDetails: Boolean = false,
    private val enableAudio: Boolean
) : DataProvider {
    public constructor(revealIdentifiers: Boolean = false, showLocationDetails: Boolean = false) :
        this(revealIdentifiers, showLocationDetails, true)

    override val id: String = "vehicle"
    private val main = Handler(Looper.getMainLooper())
    private var sink: ((List<Reading>) -> Unit)? = null
    private val links = mutableMapOf<String, Link>()
    private var app: Context? = null
    private var fmChecksOnly = false


    private class SessionPlans {
        val all = vehiclePlans() + hondaPlans()

        val ecoFields = mutableMapOf<Int, MutableMap<String, String>>()
        val children = all.filter { it.isNavigationChild }
        val gate = VehiclePlan("gate", "Honda 车辆", all.first { it.key == "honda" }.component,
            NAV, emptyList(), emptyList())
    }
    private var sessionPlans: SessionPlans? = null

    public companion object {

        public fun forFmSafetyChecks(): VehicleProvider = VehicleProvider().apply { fmChecksOnly = true }

        private val valueTracedReads = setOf("vehicle.honda.7", "vehicle.honda.9", "vehicle.hmodel.3", "vehicle.hmodel.4",
            "vehicle.hmodel.5", "vehicle.happ.3", "vehicle.air.3", "vehicle.eco.22", "vehicle.drive.1",
            "vehicle.drive.2", "vehicle.drive.3", "vehicle.drive.4")
        private const val NAV = "com.mitsubishielectric.ada.appservice.navigation.INavigationApService"


        private val workers = HashMap<String, ThreadPoolExecutor>()
        private val samples = ScheduledThreadPoolExecutor(1) { job ->
            Thread(job, "Vehicle-Samples").apply { isDaemon = true }
        }
        private fun worker(key: String) = workers.getOrPut(key) {
            ThreadPoolExecutor(0,1,5,TimeUnit.SECONDS,ArrayBlockingQueue(8),
                { task -> Thread(task, "Vehicle-$key").apply { isDaemon = true } })
        }
        private fun failure(e: Exception) = when (e) {
            is SecurityException -> DataState.DENIED
            is PackageManager.NameNotFoundException, is RemoteException -> DataState.UNAVAILABLE
            is IllegalArgumentException, is IllegalStateException, is java.nio.charset.CharacterCodingException -> DataState.INVALID
            else -> DataState.ERROR
        }
    }

    internal fun readTurnSignal(result: (TurnSignal?) -> Unit): Boolean =
        !fmChecksOnly && links["mitsubishi"]?.readTurnSignal(result) == true

    internal fun audioLease(): AudioLease? {
        check(Looper.myLooper() === main.looper)
        return if (enableAudio) links["mitsubishi"]?.audioLease() else null
    }


    internal fun dabLease(): DabLease? {
        check(Looper.myLooper() === main.looper)
        return if (enableAudio) links["cpu"]?.dabLease else null
    }


    public val canReadIgVoltage: Boolean
        get() {
            check(Looper.myLooper() === main.looper)
            return links["mitsubishi"]?.canMeasure == true
        }


    public fun requestIgVoltageOnce(): Boolean = requestIgVoltageOnce(ReadTraceBus.trace)

    internal fun requestIgVoltageOnce(trace: ReadTrace?): Boolean {
        check(Looper.myLooper() === main.looper)
        return links["mitsubishi"]?.measure(trace) ?: false
    }

    override fun start(context: Context, emit: (List<Reading>) -> Unit) {
        stop()
        app = context.applicationContext ?: context
        sink = emit
        refresh()
    }

    override fun refresh() {
        check(Looper.myLooper() === main.looper)
        val ctx = app ?: return
        if (!FirmwareCompatibility.vendorSupported) {
            sink?.invoke(listOf(FirmwareCompatibility.unsupported("vehicle.firmware", "车辆与 Honda 服务", "车辆")))
            return
        }
        if (fmChecksOnly) {
            ensure(ctx, vehicleInfoPlan())
            return
        }
        val plans = sessionPlans ?: SessionPlans().also { sessionPlans = it }
        for (plan in plans.all) if (!plan.isNavigationChild) ensure(ctx,plan)
        val gate = links["gate"]
        if (gate?.ready == true) {
            plans.children.forEach { ensure(ctx,it) }
        } else {
            ensure(ctx,plans.gate)
        }
    }

    override fun stop() {
        check(Looper.myLooper() === main.looper)
        sink = null
        app = null
        sessionPlans = null
        links.values.toList().forEach { it.end() }
    }

    private fun ensure(ctx: Context, plan: VehiclePlan) {
        if (app !== ctx) return
        val link = links[plan.key]
        if (link == null) {
            val created = Link(ctx,plan)
            links[plan.key] = created
            created.connect()
        } else link.refresh()
    }

    private class Sample(val data: Parcel, val arrival: Long, val registration: Long)

    private inner class Link(val ctx: Context, val plan: VehiclePlan) : ServiceConnection {
        val key = plan.key
        private val ecoFields = if (key == "eco") sessionPlans?.ecoFields else null
        val navChild = plan.isNavigationChild
        val component = ComponentName(plan.component.substringBeforeLast('.'),plan.component)
        val executor = worker(key)
        var ready = false
        @Volatile private var closed = false
        @Volatile private var locationBlocked = false

        @Volatile private var locationSink = if (key == "hnavi" && showLocationDetails) sink else null
        @Volatile private var uid = -1
        @Volatile private var bound = false
        @Volatile private var remote: IBinder? = null
        fun readTurnSignal(result: (TurnSignal?) -> Unit): Boolean {
            val service = remote ?: return false
            if (closed) return false
            val query = plan.queries.single { it.tx == 103 }
            return try {
                executor.execute {
                    val signal = try {
                        check(!closed && remote === service && service.interfaceDescriptor == plan.descriptor)
                        call(service, query = query) { wire ->

                            require(wire.int() == 2)
                            TurnSignal.decode(wire.int(), wire.int())
                        }
                    } catch (_: Exception) {
                        null
                    }
                    main.post { result(signal.takeUnless { closed || remote !== service }) }
                }
                true
            } catch (_: RejectedExecutionException) {
                false
            }
        }

        fun audioLease(): AudioLease? {
            val service = remote ?: return null
            return AudioLease(service, plan.descriptor) { !closed && remote === service }
        }
        @Volatile var dabLease: DabLease? = null
            private set
        private var busy = false
        @Volatile private var voltageRegistered = false
        @Volatile private var armed = 0L
        private var serial = 0L
        private var awaiting = false
        private var javaReturned = false
        private var voltageWindowStart = 0L
        private var candidate: Reading? = null
        val canMeasure: Boolean get() = key == "mitsubishi" && !closed && remote != null &&
            !busy && !awaiting && voltageRegistered
        private val measureTimeout = Runnable {
            if (awaiting && !closed) {
                val phase = when {
                    javaReturned -> ReadTracePhase.NO_RECEIPT
                    armed == 0L -> ReadTracePhase.NOT_SENT
                    else -> ReadTracePhase.TIMEOUT
                }
                completeVoltage(DataState.UNAVAILABLE,"3 秒内未同时观察到 Java 调用返回和 IG 电压广播", phase = phase)
                flush.run()
                if (busy) fail(DataState.UNAVAILABLE,"IG 电压服务响应超时")
            }
        }

        private val registered = linkedMapOf<VehicleWatch, Callback>()
        private val waiting = linkedMapOf<String,Reading>()
        private val latest = linkedMapOf<String, Reading>()


        private var beaconAt = -1L
        private var beaconRows: List<Reading> = emptyList()
        private var cleanupQueued = false
        private val flush = Runnable {
            val batch = synchronized(waiting) { waiting.values.toList().also { waiting.clear() } }
            if (!closed && !locationBlocked && batch.isNotEmpty()) {
                batch.forEach { latest[it.id] = it }
                sink?.invoke(batch)
            }
        }
        private val timeout = Runnable {
            if (!closed) fail(DataState.UNAVAILABLE, if (remote == null) "未收到已启动服务的绑定回调" else "读取超时，已丢弃迟到结果")
        }



        private fun canReceiveLocation(): Boolean {
            if (closed || locationBlocked || !showLocationDetails) return false
            val granted = try {
                ctx.checkPermission(android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.os.Process.myPid(), android.os.Process.myUid()) == PackageManager.PERMISSION_GRANTED
            } catch (caught: RuntimeException) {
                ReadTrace.failure(caught)
                null
            }
            if (granted == true) return !closed && !locationBlocked
            val emit = synchronized(waiting) {
                if (closed || locationBlocked) return false
                locationBlocked = true
                waiting.clear()
                locationSink
            }

            if (granted == false) emit?.locationDenied()
            main.post {
                if (!closed) {
                    if (granted == false) fail(DataState.DENIED,"定位权限已失效")
                    else fail(DataState.UNAVAILABLE,"定位权限暂时无法核实")
                }
            }
            return false
        }

        private fun Reading.expiredBeacon(now: Long) =
            copy(value=null, state=DataState.UNAVAILABLE, observedAtMillis=now,
                detail="当前信标报文未提供该字段", sampledAtMillis=null, valueType=null)


        private fun offerQuery(query: VehicleQuery, rows: List<Reading>) {
            if (ecoFields == null || (query.tx !in 1..5 && query.tx != 9 && query.tx != 19)) {
                offer(rows)
                return
            }
            val fields = ecoFields.getOrPut(query.tx) { mutableMapOf() }
            val current = rows.associateBy { it.id }
            val missing = fields.mapNotNull { [id, label] ->
                if (id in current) return@mapNotNull null
                Reading(id, label, plan.group, null, state = DataState.UNAVAILABLE,
                    source = plan.descriptor + " #" + query.tx, detail = "本次能耗查询未提供该字段")
            }
            for (row in rows) fields[row.id] = row.label
            offer(if (missing.isEmpty()) rows else rows + missing)
        }

        private fun offer(batch: List<Reading>, reportAt: Long? = null) {
            if (batch.isEmpty() || closed || locationBlocked) return
            synchronized(waiting) {
                if (closed || locationBlocked || (reportAt != null && reportAt < beaconAt)) return
                if (waiting.isEmpty()) main.postDelayed(flush,100)
                if (reportAt != null) {

                    val present = batch.mapTo(HashSet()) { it.id }
                    val now = batch.first().observedAtMillis
                    for (old in beaconRows) if (old.id !in present) waiting[old.id] = old.expiredBeacon(now)
                    beaconRows = batch
                    beaconAt = reportAt
                }
                batch.forEach { waiting[it.id] = it }
            }
        }
        private fun state(state: DataState, detail: String) = Reading("vehicle.$key.connection",plan.group+"服务",
            plan.group,null,state=state,source=plan.descriptor,detail=detail)
        private fun fail(state: DataState, message: String) {
            if (closed) return
            end()
            sink?.invoke(listOf(state(state,message)))
        }
        private fun abort(e: Exception) {
            main.post { fail(failure(e),e.javaClass.simpleName) }
        }

        private fun reportVoltage(state: DataState, detail: String, row: Reading? = null) {
            offer(listOf(Reading("vehicle.mitsubishi.93","IG 电压（单次）",plan.group,row?.value,state=state,
                source=plan.descriptor+" #93 → #91",observedAtMillis=row?.observedAtMillis ?: System.currentTimeMillis(),
                detail=detail,valueType="Int")))
        }

        private fun completeVoltage(state: DataState, detail: String, row: Reading? = null,
                                    phase: ReadTracePhase = ReadTracePhase.OBSERVED) {

            ReadTrace.listener?.reportDetails("vehicle.mitsubishi.93.observation", phase,
                if (row == null) voltageWindowStart else 0L, state,
                response = row?.value?.toIntOrNull()?.let { "raw=$it;unit=unconfirmed;association=unverified" })
            awaiting = false
            armed = 0
            candidate = null
            main.removeCallbacks(measureTimeout)
            reportVoltage(state,detail,row)
        }

        private fun finishIfReady() {
            val observed = candidate ?: return
            if (javaReturned && awaiting) completeVoltage(DataState.OK,
                "窗口内 Java 调用返回 0 并收到 IG 电压广播，不能确认底层受理或广播归属，单位未知",observed)
        }

        private fun onVoltage(token: Long, row: Reading) {
            if (closed || !awaiting || armed != token || candidate != null ||
                row.state != DataState.OK || row.value == null) return
            candidate = row
            finishIfReady()
        }

        fun measure(trace: ReadTrace?): Boolean {
            if (!canMeasure) return false
            val service = remote ?: return false
            val token = ++serial
            awaiting = true
            voltageWindowStart = SystemClock.elapsedRealtimeNanos()
            javaReturned = false
            busy = true
            main.postDelayed(measureTimeout,3000L)
            reportVoltage(DataState.WAITING,"等待固定测量请求和 IG 电压广播")
            try {
                executor.execute {
                    var began = false
                    try {
                        if (closed) {
                            trace?.report("vehicle.mitsubishi.93", ReadTracePhase.NOT_SENT, 0L, DataState.UNAVAILABLE)
                            return@execute
                        }
                        if (service.interfaceDescriptor != plan.descriptor) throw SecurityException("descriptor")
                        if (closed || !voltageRegistered) {
                            trace?.report("vehicle.mitsubishi.93", ReadTracePhase.NOT_SENT, 0L, DataState.UNAVAILABLE)
                            return@execute
                        }
                        armed = token
                        began = true
                        val result = ReadTraceBus.withTrace(trace) {
                            ReadTraceBus.value("vehicle.mitsubishi.93",
                                { if (it == 0) DataState.WAITING else DataState.ERROR }, ::failure,
                                request = "args=[]", response = { "java_return=$it" }) {
                                call(service, 93) { it.int() }
                            }
                        }
                        main.post {
                            if (!closed && awaiting && armed == token) {
                                if (result == 0) { javaReturned = true; finishIfReady() }
                                else completeVoltage(DataState.ERROR,"服务返回 $result")
                            }
                        }
                    } catch (e: Exception) {
                        if (!began) trace?.report("vehicle.mitsubishi.93", ReadTracePhase.NOT_SENT, 0L, failure(e))
                        ReadTrace.failure(e)
                        main.post { if (!closed && awaiting) completeVoltage(failure(e),e.javaClass.simpleName) }
                    } finally {
                        if (closed) release()
                        main.post { busy = false; if (closed) queueRelease() }
                    }
                }
            } catch (caught: RejectedExecutionException) {
                ReadTrace.failure(caught)
                busy = false
                completeVoltage(DataState.UNAVAILABLE,"测量队列已满", phase = ReadTracePhase.NOT_SENT)
                return false
            }
            return true
        }

        fun connect() {
            main.postDelayed(timeout,6000)
            offer(listOf(state(DataState.WAITING,"等待已启动的系统服务")))
            try {
                executor.execute {
                    if (closed) return@execute
                    try {
                        val pm = ctx.packageManager
                        val info = pm.getServiceInfo(component,0)
                        val ai = info.applicationInfo
                        if (info.name != component.className || info.packageName != component.packageName ||
                            !info.exported || !info.enabled || !ai.enabled ||
                            ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0)
                            throw SecurityException("System component required")
                        val permission = info.permission
                        if (permission != null && ctx.checkCallingOrSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                            main.post { fail(DataState.DENIED,"未授权 $permission") }
                            return@execute
                        }
                        val intent = Intent(plan.descriptor)
                        if (navChild) {

                            intent.setPackage(component.packageName)
                            val only = pm.queryIntentServices(intent,0).singleOrNull()?.serviceInfo
                            if (only == null || only.packageName != info.packageName || only.name != info.name ||
                                only.applicationInfo.uid != ai.uid) throw SecurityException("Unexpected action handler")
                        } else intent.component = component
                        uid = ai.uid
                        if (closed) return@execute
                        bound = ctx.bindService(intent,this,0)
                        if (closed || !bound) {
                            unbind()
                            main.post { fail(DataState.UNAVAILABLE,"服务不可绑定") }
                        }
                    } catch (e: Exception) {
                        ReadTrace.failure(e)
                        abort(e)
                    }
                }
            } catch (e: RejectedExecutionException) {
                ReadTrace.failure(e)
                abort(e)
            }
        }

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            if (closed) return
            if (component != name || remote != null) {
                fail(DataState.DENIED,"服务组件或会话发生变化")
                return
            }
            remote = service
            refresh()
        }
        override fun onServiceDisconnected(name: ComponentName) {
            fail(DataState.UNAVAILABLE,"服务已离线")
        }
        private fun unbind() {
            try { ctx.unbindService(this) } catch (caught: RuntimeException) {
                ReadTrace.failure(caught)

            }
        }
        fun end() {
            if (closed) return
            closed = true
            locationSink = null
            ready = false
            voltageRegistered = false
            if (awaiting) ReadTraceBus.report("vehicle.mitsubishi.93.observation", ReadTracePhase.CANCELLED,
                voltageWindowStart)
            awaiting = false
            armed = 0L
            candidate = null
            main.removeCallbacks(measureTimeout)
            links.remove(key)
            if (key == "gate") {
                links.values.filter { it.navChild }.forEach { it.end() }
            }
            main.removeCallbacks(timeout)
            main.removeCallbacks(flush)
            synchronized(waiting) {
                waiting.clear()
                beaconRows = emptyList()
            }
            if (bound) unbind()
            if (remote != null && !busy) queueRelease()
            val endedAt = System.currentTimeMillis()
            val stale = latest.values.mapNotNull {
                if (it.id.startsWith("vehicle.mitsubishi.58.callback.1.") ||
                    it.id.startsWith("vehicle.cpu.229.callback.8.")) {
                    return@mapNotNull it.copy(value=null, state=DataState.UNAVAILABLE, observedAtMillis=endedAt,
                        detail="VIN 分段订阅已结束", sampledAtMillis=null, valueType=null)
                }
                if (it.id.startsWith("vehicle.hbcn.1.callback.1.") ||
                    it.id.startsWith("vehicle.cpu.239.callback.4.")) return@mapNotNull it.expiredBeacon(endedAt)

                if (it.callbackReceipt?.hasPayload == false)
                    return@mapNotNull it.copy(value=null,state=DataState.UNAVAILABLE,detail="通知订阅已结束",
                        sampledAtMillis=null,valueType=null)

                if (key == "hnavi" && (it.id.startsWith("vehicle.hnavi.2.") ||
                    it.id.startsWith("vehicle.hnavi.4.callback.1."))) {
                    return@mapNotNull it.copy(value=null,state=DataState.UNAVAILABLE,detail="导航位置订阅已结束")
                }
                when (it.state) {
                    DataState.OK, DataState.CACHED -> it.copy(state=DataState.CACHED,detail=it.detail+" · 服务已断开")
                    DataState.WAITING -> it.copy(state=DataState.UNAVAILABLE,value=null,detail="订阅已结束")
                    else -> null
                }
            }
            latest.clear()
            if (stale.isNotEmpty()) sink?.invoke(stale)
        }


        private fun queueRelease(attempt: Int = 0) {
            if (cleanupQueued || remote == null) return
            cleanupQueued = true
            try { executor.execute { release() } }
            catch (caught: RejectedExecutionException) {
                ReadTrace.failure(caught)
                if (attempt < 2) {
                    main.postDelayed({ cleanupQueued = false; queueRelease(attempt + 1) },300)
                } else {
                    com.ohyooo.my16ada.sdk.SdkWarning.RELEASE_BUSY.report()
                }
            }
        }

        fun refresh() {
            val service = remote ?: return
            if (busy || closed || awaiting) return
            main.removeCallbacks(timeout)
            main.postDelayed(timeout,if (key in listOf("honda","hmodel","hvr")) 25000L else 10000L)
            busy = true
            try {
                executor.execute {
                    try {
                        if (closed) return@execute
                        if (service.interfaceDescriptor != plan.descriptor) throw SecurityException("Descriptor mismatch")
                        if (key == "gate") {

                            val active = ReadTraceBus.value("vehicle.gate.6",
                                { if (it) DataState.CACHED else DataState.UNAVAILABLE }, ::failure,
                                request = "args=[]", response = { "cache_present_derived=$it" }) {
                                call(service, 6) { wire -> wire.navActive() }
                            }
                            main.post {
                                if (!closed) {
                                    if (active) {
                                        ready = true
                                        sessionPlans?.children?.forEach { ensure(ctx,it) }
                                    } else fail(DataState.UNAVAILABLE,"导航时区缓存为空，未确认导航已活跃，跳过 Honda 绑定")
                                }
                            }
                        } else {
                            if (key == "cpu") {

                                plan.watches.forEach { w ->
                                    if (closed) return@execute
                                    if ((enableAudio || w.id != "vehicle.cpu.215") && w !in registered)
                                        subscribe(service,w)
                                }
                            }
                            fun blocked(id: String, label: String) {
                                offer(listOf(Reading(id,label,plan.group,null,source=plan.descriptor,
                                    state=if (showLocationDetails) DataState.DENIED else DataState.UNAVAILABLE,
                                    detail=if (showLocationDetails) "缺少定位权限" else "本次连接未选择显示位置详情")))
                            }
                            plan.queries.forEach { q ->
                                if (closed) return@execute
                                if (!enableAudio && q.id == "vehicle.mitsubishi.13.5") return@forEach
                                val location = q.type == "HondaLocation"
                                if (location && !canReceiveLocation()) {
                                    if (locationBlocked) return@execute
                                    blocked(q.id,q.label)
                                    return@forEach
                                }
                                try {
                                    val parameters = q.arg?.let { mapOf("arg_selector" to it.toLong()) }.orEmpty()
                                    val scalar = q.id in valueTracedReads || q.id.startsWith("vehicle.mitsubishi.12.") ||
                                        q.id.startsWith("vehicle.mitsubishi.13.")
                                    val request = when {
                                        q.arg == null -> "tx=${q.tx};args=[]"
                                        else -> "tx=${q.tx};selector=${q.arg}"
                                    }
                                    val batch = ReadTraceBus.rows(q.id, ::failure, parameters, request = request,
                                        response = { rows ->
                                            when {
                                                q.id == "vehicle.mitsubishi.103" ->
                                                    vehicleTraceValues(rows, q.id, listOf("右", "左"))
                                                scalar -> rows.singleOrNull()?.takeIf { it.id == q.id }
                                                    ?.vehicleTraceScalar()?.let { "value=$it" }
                                                else -> null
                                            }
                                        }) {
                                        call(service, query = q) {
                                            if (location && !canReceiveLocation()) throw SecurityException()
                                            it.query(plan,q)
                                        }
                                    }
                                    if (!location || canReceiveLocation()) offerQuery(q, batch)
                                } catch (e: RemoteException) { throw e }
                                catch (e: Exception) {
                                    ReadTrace.failure(e)
                                    offerQuery(q, listOf(Reading(q.id,q.label,plan.group,null,state=failure(e),
                                        source=plan.descriptor+" #"+q.tx,detail=e.javaClass.simpleName)))
                                }
                            }
                            if (key != "cpu") plan.watches.forEach { w ->
                                if (closed) return@execute
                                if (!enableAudio && w.id == "vehicle.mitsubishi.1.5") return@forEach
                                if (key == "hnavi" && !canReceiveLocation()) {
                                    if (locationBlocked) return@execute
                                    blocked(w.id+".subscription",w.label)
                                    return@forEach
                                }
                                if (w !in registered) subscribe(service,w)
                            }
                        }
                    } catch (e: Exception) {
                        ReadTrace.failure(e)
                        abort(e)
                    }
                    finally {
                        if (closed) release()
                        main.post {
                            busy = false
                            if (!closed) {
                                main.removeCallbacks(timeout)
                                offer(listOf(state(DataState.CACHED,"已连接，读取时间不代表车辆采样时间")))
                            } else queueRelease()
                        }
                    }
                }
            } catch (e: RejectedExecutionException) {
                ReadTrace.failure(e)
                busy = false; abort(e)
            }
        }


        private fun <T> call(service: IBinder, code: Int? = null, callback: Callback? = null, query: VehicleQuery? = null, read: (VehicleWire) -> T): T {
            check(FirmwareCompatibility.vendorSupported)
            val request = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                val tx = query?.tx ?: requireNotNull(code)
                val arg = query?.arg
                request.writeInterfaceToken(plan.descriptor)
                if (key == "cpu" && callback == null) {

                    require(tx == 152 && arg == 0)
                    request.writeInt(0)
                    request.writeInt(0)
                } else if (callback != null) {
                    require(tx == callback.watch.add || tx == callback.watch.remove)
                    request.writeStrongBinder(callback)
                    if (tx == callback.watch.add) callback.watch.args.forEach { request.writeInt(it) }
                } else if (key == "hvr" && tx == 12) {
                    request.writeString(when (query?.id) {
                        "vehicle.hvr.12.prompt" -> "VoicePrompt"
                        "vehicle.hvr.12.onepush" -> "OnePushOperation"
                        else -> error("Unsupported setting key")
                    })
                } else if (arg != null) request.writeInt(arg)
                if (query != null) query.transact(service, request, reply)
                else service.transactLogged(plan.descriptor, tx, request, reply)
                require(reply.dataAvail() in 4..262144)
                reply.readException()
                val wire = VehicleWire(reply,revealIdentifiers)
                return read(wire).also { wire.finish() }
            } finally { request.recycle(); reply.recycle() }
        }

        private fun subscribe(service: IBinder, w: VehicleWatch) {
            val callback = Callback(w)
            registered[w] = callback
            val channel = w.id+".subscription"
            val source = plan.descriptor+" #"+w.add
            try {
                val result = call(service, w.add, callback) { if (w.result == "V") null else it.int() }
                val success = when (w.result) {
                    "I" -> if (w.add == 1) result == 0 || result == 1 else result == 0
                    "Z" -> result == 1
                    "V" -> true
                    else -> false
                }
                if (success) callback.registeredAt = SystemClock.elapsedRealtime() else remove(service,callback)
                if (success && key == "cpu" && w.add == 215) {
                    val lease = DabLease { !closed && callback.accepting && remote === service && service.isBinderAlive }
                    callback.dab = lease
                    dabLease = lease
                }
                if (w.add == 91 && key == "mitsubishi") voltageRegistered = success
                synchronized(callback) {
                    if (success && callback.received) return
                    offer(listOf(Reading(channel,w.label+"订阅",plan.group,result?.toString(),
                    state=if (success) DataState.WAITING else DataState.ERROR,source=source,
                    detail=when {
                        !success -> "服务拒绝订阅"
                        w.result == "V" -> "注册无返回值，等待有效回调"
                        w.result == "I" && w.add == 1 -> "注册时返回驾驶限制缓存"
                        w.add == 91 -> "仅被动等待 IG 电压事件，注册本身不触发采样"
                        else -> "订阅返回码，非车辆采样"
                    })))
                }
            } catch (e: Exception) {
                ReadTrace.failure(e)
                remove(service,callback)
                offer(listOf(Reading(channel,w.label+"订阅",plan.group,null,state=failure(e),source=source,
                    detail=e.javaClass.simpleName)))
                if (e is RemoteException) throw e
            }
        }

        private fun remove(service: IBinder, cb: Callback) {
            val w = cb.watch
            cb.accepting = false
            try {
                call(service, w.remove, cb) { if (w.result != "V") it.int() }
                registered.remove(w)
            } catch (caught: Exception) {
                ReadTrace.failure(caught)

            }
        }
        private fun release() {
            val service = remote ?: return
            registered.values.toList().forEach { remove(service,it) }
            registered.clear()
            remote = null
        }

        private inner class Callback(val watch: VehicleWatch) : Binder() {
            @Volatile var accepting = true
            @Volatile var registeredAt = 0L
            @Volatile var dab: DabLease? = null
            private val seen = mutableSetOf<String>()
            private val pendingSamples = if (watch.id == "vehicle.cpu.229") HashMap<Int, Sample>() else null


            private fun queueSample(code: Int, event: VehicleEvent, data: Parcel, arrival: Long, registration: Long) {
                val pending = checkNotNull(pendingSamples)
                val copy = Parcel.obtain()
                try {
                    copy.appendFrom(data, data.dataPosition(), data.dataAvail())
                    copy.setDataPosition(0)
                } catch (error: Exception) {
                    copy.recycle()
                    throw error
                }
                val old = synchronized(pending) { pending.put(code, Sample(copy, arrival, registration)) }
                if (old != null) {
                    old.data.recycle()
                    return
                }
                samples.schedule({
                    val sample = synchronized(pending) { pending.remove(code) } ?: return@schedule
                    try {
                        if (!closed && accepting) decode(code, event, sample.data, null,
                            sample.arrival, sample.registration, null, true)
                    } finally {
                        sample.data.recycle()
                    }
                }, 100, TimeUnit.MILLISECONDS)
            }

            @Volatile var received = false
            init { attachInterface(null,watch.descriptor) }
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                val reportAt = if ((watch.id == "vehicle.hbcn.1" && code == 1) ||
                    (watch.id == "vehicle.cpu.239" && code == 4)) SystemClock.elapsedRealtimeNanos() else null
                val arrival = SystemClock.elapsedRealtime()
                val registration = registeredAt
                if (closed || !accepting || getCallingUid() != uid) return false
                if (code == INTERFACE_TRANSACTION) {
                    reply?.writeString(watch.descriptor)
                    return true
                }
                val event = watch.events[code] ?: return false
                if (event.oneway != ((flags and FLAG_ONEWAY) != 0) || (!event.oneway && reply == null)) return false
                return decode(code, event, data, reply, arrival, registration, reportAt, false)
            }

            @IgnorableReturnValue
            private fun decode(code: Int, event: VehicleEvent, data: Parcel, reply: Parcel?, arrival: Long,
                               registration: Long, reportAt: Long?, sampled: Boolean): Boolean {
                var payloadFailed = false
                var wire: VehicleWire? = null
                return try {
                    if (!sampled) {
                        data.enforceInterface(watch.descriptor)
                        if (pendingSamples != null && event.oneway &&
                            (code == 5 || code == 6 || code == 18 || code == 184) &&
                            data.dataAvail() in 1..256 && !data.hasFileDescriptors()) {
                            queueSample(code, event, data, arrival, registration)
                            return true
                        }
                    }

                    if (!enableAudio && when (watch.id) {
                            "vehicle.cpu.221", "vehicle.cpu.223", "vehicle.cpu.227" -> code == 1
                            "vehicle.cpu.237" -> code == 2 || code == 3
                            else -> false
                        }) {
                        if (!event.oneway) reply?.writeNoException()
                        return true
                    }
                    if (key == "hnavi" && !canReceiveLocation()) return false
                    val token = armed
                    val batch = try {
                        val decoder = VehicleWire(data, revealIdentifiers)
                        wire = decoder
                        decoder.event(plan,watch,code,event) { channel ->
                            synchronized(seen) { seen.add(channel) }
                        }
                    } catch (error: Exception) {
                        payloadFailed = true

                        if (!closed && accepting) traceVehicleObservation(watch.id, code, event, null)
                        throw error
                    }
                    if (key == "hnavi" && !canReceiveLocation()) return false
                    if (!closed && accepting && !(watch.add == 91 && token != 0L))
                        traceVehicleObservation(watch.id, code, event, batch.takeIf { data.dataAvail() == 0 })

                    if (data.dataAvail() == 0 && batch.isNotEmpty() && !(watch.add == 91 && token != 0L)) {
                        Reading.CallbackReceipt(registration, arrival, event.fields.isNotEmpty()).attachTo(batch)
                    }
                    if (code == 5) dab?.acceptRadio(batch, arrival)
                    if (code == 10) dab?.acceptDisc(batch, arrival)
                    if (code == 12) dab?.accept(batch, arrival)
                    synchronized(this) {
                        if (!received) {
                            received = true
                            offer(listOf(Reading(watch.id+".subscription",watch.label+"订阅",plan.group,null,
                                state=DataState.CACHED,source=watch.descriptor,detail="已收到回调，数据有效性见各字段")))
                        }
                    }
                    if (watch.add == 91 && token != 0L && batch.size == 1) {
                        main.post { onVoltage(token,batch.single()) }
                    }
                    offer(batch, reportAt)
                    if (!event.oneway) reply?.writeNoException()
                    true
                } catch (caught: Exception) {
                    ReadTrace.failure(caught)
                    if (code == 5) dab?.acceptRadio(emptyList(), arrival)
                    if (code == 10) dab?.acceptDisc(emptyList(), arrival)
                    if (code == 12) dab?.accept(emptyList(), arrival)
                    val failure = Reading(watch.id+".callback."+code,watch.label,plan.group,null,state=DataState.INVALID,
                        source=watch.descriptor,detail="回调与已验证的 Parcel 布局不一致")
                    val vinFields = vinKeys(watch.id, code)
                    val frame = if (watch.id == "vehicle.cpu.229") phoneFrames[code] else null
                    val suffix = wire?.suffix.orEmpty()
                    val signals = if (watch.id == "vehicle.air.14" && code == 1 && suffix == AC_STATE_SUFFIX)
                        climateHeaderKeys else ecoSignalKeys(watch.id, code, suffix)

                    if (watch.id == "vehicle.air.21" && code == 1 && event.name == "notifyAcDisplayData") {
                        offer(listOf(failure) + climateDisplayKeys.map { failure.copy(id = "${failure.id}.$it") }, reportAt)
                    } else if (payloadFailed && signals != null) {
                        offer(listOf(failure) + signals.map { failure.copy(id = "${failure.id}$suffix.$it") }, reportAt)
                    } else if (watch.id == "vehicle.air.32" && code == 1 && event.name == "notifyClimateStatus" &&
                        caught !is SecurityException
                    ) {
                        offer(listOf(failure, failure.copy(id = "${failure.id}.climate")), reportAt)
                    } else if (payloadFailed && frame != null) {
                        val keys = busKeysForFrame(frame) + frame.fields.keys.map { "CAN_DATA_$it" }
                        offer(listOf(failure) + keys.map { failure.copy(id = "${failure.id}.$it") }, reportAt)
                    } else if (payloadFailed && vinFields != null) {
                        offer(listOf(failure) + vinFields.map {
                            failure.copy(id = "${failure.id}.$it", label = "${watch.label} · $it")
                        }, reportAt)
                    } else if (payloadFailed && when (watch.id) {
                        "vehicle.mitsubishi.9" -> code == 1 || code == 2
                        "vehicle.mitsubishi.91", "vehicle.mitsubishi.98" -> code == 1
                        "vehicle.cpu.229" -> code == 184
                        else -> false
                    }) {

                        val invalid = event.fields.split(',').map { field ->
                            val name = field.substringBefore('=')
                            failure.copy(id = "${failure.id}.$name", label = "${watch.label} · ${event.name} · $name",
                                source = "${watch.descriptor} #$code")
                        }
                        offer(listOf(failure) + invalid, reportAt)
                    } else offer(listOf(failure), reportAt)
                    false
                }
            }
        }
    }
}

private fun Reading.vehicleTraceScalar(): String? {
    if (state != DataState.OK && state != DataState.CACHED) return null
    return when (valueType) {
        "Boolean" -> value?.takeIf { it == "true" || it == "false" }
        "Long" -> value?.toLongOrNull()?.toString()
        "Double" -> value?.toDoubleOrNull()?.takeIf { it.isFinite() }?.toString()

        "Int" -> value?.substringAfterLast(" (")?.removeSuffix(")")?.toIntOrNull()?.toString()
        else -> null
    }
}

private val vehicleTraceAliases = mapOf(
    "右" to "rightRaw", "左" to "leftRaw",
    "status.C_BACKLTSW" to "backLightRaw", "backLight" to "backLightRaw",
    "C_DIST_FRONT_LEFT" to "fl", "C_DIST_FRONT_RIGHT" to "fr", "C_DIST_FRONT_CENTER" to "fc",
    "C_DIST_REAR_LEFT" to "rl", "C_DIST_REAR_RIGHT" to "rr", "C_DIST_REAR_CENTER" to "rc",
    "C_DIST_FRONT_C_LEFT" to "fcl", "C_DIST_FRONT_C_RIGHT" to "fcr",
    "C_DIST_REAR_C_LEFT" to "rcl", "C_DIST_REAR_C_RIGHT" to "rcr",
    "acState.DrSettingTemperature" to "driverSetTempRaw",
    "acState.AsSettingTemperature" to "passengerSetTempRaw"
)

private val vehicleTraceStatusWatches = setOf(
    "vehicle.mitsubishi.3", "vehicle.mitsubishi.5", "vehicle.mitsubishi.14",
    "vehicle.mitsubishi.29", "vehicle.mitsubishi.75", "vehicle.mitsubishi.89"
)

private fun vehicleTraceValues(rows: List<Reading>, id: String, fields: List<String>): String? =
    fields.mapNotNull { field ->
        val raw = rows.firstOrNull { it.id == "$id.$field" }?.vehicleTraceScalar() ?: return@mapNotNull null

        if (field.startsWith("C_DIST_") && raw.toIntOrNull()?.let { it in 0..15 } != true) return@mapNotNull null
        "${vehicleTraceAliases[field] ?: field}=$raw"
    }.joinToString(" ").takeIf { it.isNotEmpty() }

private fun traceVehicleObservation(watchId: String, code: Int, event: VehicleEvent, batch: List<Reading>?) {
    if (ReadTraceBus.trace == null) return
    val fields = when {
        watchId == "vehicle.mitsubishi.9" && code == 1 -> listOf("angle")
        code == 1 && watchId in vehicleTraceStatusWatches -> listOf("status")
        watchId == "vehicle.mitsubishi.100" && code == 1 -> listOf("gear")
        watchId == "vehicle.mitsubishi.37" && code == 1 -> listOf("status.C_BACKLTSW")
        watchId == "vehicle.mitsubishi.60" && code == 2 -> listOf("backLight")
        watchId == "vehicle.mitsubishi.52" && code == 1 -> listOf(
            "C_DIST_FRONT_LEFT", "C_DIST_FRONT_RIGHT", "C_DIST_FRONT_CENTER",
            "C_DIST_REAR_LEFT", "C_DIST_REAR_RIGHT", "C_DIST_REAR_CENTER"
        )
        watchId == "vehicle.mitsubishi.96" && code == 1 -> listOf(
            "C_DIST_FRONT_LEFT", "C_DIST_FRONT_C_LEFT", "C_DIST_FRONT_C_RIGHT", "C_DIST_FRONT_RIGHT",
            "C_DIST_REAR_LEFT", "C_DIST_REAR_C_LEFT", "C_DIST_REAR_C_RIGHT", "C_DIST_REAR_RIGHT"
        )
        watchId == "vehicle.mitsubishi.9" && code == 2 -> listOf("error")
        watchId == "vehicle.mitsubishi.58" && code == 1 -> listOf("C_VINDATACOUNT", "C_UNREGISTERING", "C_FIEEPROMFAIL")
        watchId == "vehicle.mitsubishi.98" && code == 1 -> listOf("pulse", "voltage")
        watchId == "vehicle.honda.1" && (code == 4 || code == 5) -> listOf("status")
        watchId == "vehicle.happ.1" && code == 1 -> listOf("status")
        watchId == "vehicle.air.21" && code == 1 -> listOf(
            "acState.fanDisplayLevel", "acState.acDisplayEnabled",
            "acState.DrSettingTemperature", "acState.AsSettingTemperature"
        )
        watchId == "vehicle.air.23" && code == 1 -> listOf("acState", "bcanStatus")
        watchId == "vehicle.air.29" && code == 1 -> listOf("temperatureShift", "bcanStatus")
        watchId == "vehicle.air.32" && code == 1 -> listOf("climate", "bcanStatus", "displayMode")
        watchId == "vehicle.eco.15" && code in 1..3 -> listOf("canStatus")
        else -> emptyList()
    }
    val id = "$watchId.callback.$code"
    val counts = batch?.groupingBy { it.state }?.eachCount().orEmpty()
    val state = when {
        batch == null -> DataState.INVALID
        batch.isEmpty() -> DataState.UNAVAILABLE
        else -> counts.keys.singleOrNull()
    }
    val response = batch?.let { vehicleTraceValues(it, id, fields) ?: ReadTraceBus.summary(it) }
    ReadTraceBus.report(id, ReadTracePhase.OBSERVED, 0L, state, counts,
        request = "${event.name}(${event.fields})", response = response)
}
