
package com.ohyooo.my16ada.sdk.database

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.RemoteException
import com.ohyooo.my16ada.sdk.DataProvider
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.DatabaseFailure
import com.ohyooo.my16ada.sdk.FirmwareCompatibility
import com.ohyooo.my16ada.sdk.ReadTrace
import com.ohyooo.my16ada.sdk.ReadTraceBus
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.locationDenied
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean


public class DatabaseProvider(
    private val revealIdentifiers: Boolean = false,
    cameraGuidePointIndices: IntArray = intArrayOf(),
    audioTrackNumbers: IntArray = intArrayOf(),
    private val fuelLogLimit: Int = 512,
    private val showLocationDetails: Boolean = false,
    private val showAudioDetails: Boolean = false,
    private val enableAudio: Boolean
) : DataProvider {
    public constructor(revealIdentifiers: Boolean = false,
        cameraGuidePointIndices: IntArray = intArrayOf(), audioTrackNumbers: IntArray = intArrayOf(),
        fuelLogLimit: Int = 512, showLocationDetails: Boolean = false, showAudioDetails: Boolean = false) :
        this(revealIdentifiers, cameraGuidePointIndices, audioTrackNumbers, fuelLogLimit,
            showLocationDetails, showAudioDetails, true)

    init {
        require(cameraGuidePointIndices.size <= 914 && audioTrackNumbers.size <= 64)
        require(fuelLogLimit in 0..1024)
    }
    private val guide = cameraGuidePointIndices.distinct().toIntArray()
    private val tracks = if (enableAudio) audioTrackNumbers.distinct().toIntArray() else intArrayOf()
    override val id: String = "database"
    private val main = Handler(Looper.getMainLooper())
    private var ctx: Context? = null
    private var sink: ((List<Reading>) -> Unit)? = null
    private var active: Session? = null
    private val previous = mutableMapOf<String,List<Reading>>()

    private class DbRefusal(val failure: DatabaseFailure) : SecurityException()

    private companion object {

        private val unitSoundSelectors = setOf(29, 65, 66, 78, 88, 89, 90, 91, 92, 113, 114, 115, 139, 140, 141,
            142, 143, 144, 145, 146, 171, 172, 176, 190, 195)
        private val hftSoundSelectors = setOf(1, 10, 11)
        const val PACKAGE = "com.mitsubishielectric.ada.framework.vehicledbmanager"
        const val PERMISSION = "com.mitsubishielectric.ada.permission.VEHICLE_RW"
        val target = ComponentName(PACKAGE, "$PACKAGE.VehicleDbManager")

        val executor = ThreadPoolExecutor(0,1,5,TimeUnit.SECONDS,ArrayBlockingQueue(1),
            { job -> Thread(job,"Database-MY16ADA").apply { isDaemon = true } })
        fun failureNote(e: Exception): String = (e as? DbRefusal)?.failure?.note ?: e.javaClass.simpleName
        fun classify(e: Exception) = when(e) {
            is DbRefusal -> e.failure.state
            is SecurityException -> DataState.DENIED
            is RemoteException, is PackageManager.NameNotFoundException -> DataState.UNAVAILABLE
            is IllegalArgumentException, is IllegalStateException -> DataState.INVALID
            else -> DataState.ERROR
        }
    }
    override fun start(context: Context, emit: (List<Reading>) -> Unit) {
        stop()
        ctx = context.applicationContext ?: context
        sink = emit
        refresh()
    }
    override fun refresh() {
        check(Looper.myLooper() === main.looper)
        val app = ctx ?: return
        if (!FirmwareCompatibility.vendorSupported) {
            sink?.invoke(listOf(FirmwareCompatibility.unsupported("database.connection","车辆数据库","车辆历史")))
            return
        }
        if (active != null) return
        val session = Session(app, sink ?: return)
        active = session
        session.launch()
    }
    override fun stop() {
        check(Looper.myLooper() === main.looper)
        sink = null
        ctx = null
        previous.clear()
        active?.close()
    }
    private inner class Session(
        val app: Context, private val original: (List<Reading>) -> Unit
    ) : Runnable {
        @Volatile private var closed = false
        @Volatile private var current: Link? = null


        private val staged = HashMap(previous)

        private val plans by lazy {
            val current = databasePlans
            if (enableAudio) current else current.mapNotNull { plan ->
                when (plan.key) {

                    "Av", "VoicePortal" -> null
                    "Unit" -> DbPlan(plan.key, plan.group, plan.fields.values.filterNot { it.code in unitSoundSelectors },
                        plan.queries)
                    "Hft" -> DbPlan(plan.key, plan.group, plan.fields.values.filterNot { it.code in hftSoundSelectors },
                        plan.queries.filterNot { it.tx == 20 })
                    else -> plan
                }
            }
        }
        private val renewing = AtomicBoolean()
        private val timeout = Runnable {
            if (!closed) finish(DatabaseFailure.SESSION_TIMEOUT.state, DatabaseFailure.SESSION_TIMEOUT.note, DatabaseFailure.SESSION_TIMEOUT)
        }
        private fun status(state: DataState, message: String, failure: DatabaseFailure? = null) =
            Reading("database.connection","车辆数据库","车辆历史",null,state=state,source=target.className,detail=message)
                .apply { databaseFailure = failure }
        fun launch() {
            main.postDelayed(timeout,12000L)
            sink?.invoke(listOf(status(DataState.WAITING,"等待原车数据库服务")))
            if (closed) return
            try { executor.execute(this) }
            catch (caught: RejectedExecutionException) {
                ReadTrace.failure(caught)
                finish(DataState.UNAVAILABLE,"上一次服务调用未退出，请稍后刷新")
            }
        }
        fun close() {
            if (closed) return
            closed = true
            synchronized(staged) { staged.clear() }
            if (active === this) active = null
            main.removeCallbacks(timeout)
            executor.remove(this)
            current?.cancel()
        }
        private fun finish(state: DataState, note: String, failure: DatabaseFailure? = null) {
            if (closed) return
            close()
            sink?.invoke(listOf(status(state,note,failure)))
        }
        private fun renew() {

            if (closed || !renewing.compareAndSet(false, true)) return
            main.post {
                renewing.set(false)
                if (!closed) { main.removeCallbacks(timeout); main.postDelayed(timeout,12000L) }
            }
        }
        private fun locationState(): DataState {
            if (!showLocationDetails || closed) return DataState.UNAVAILABLE
            val result = try {
                app.checkPermission(android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.os.Process.myPid(), android.os.Process.myUid())
            } catch (caught: RuntimeException) {
                ReadTrace.failure(caught)
                return DataState.ERROR
            }
            return when (result) {
                PackageManager.PERMISSION_GRANTED -> DataState.OK
                PackageManager.PERMISSION_DENIED -> {
                    if (!closed) original.locationDenied()
                    DataState.DENIED
                }
                else -> DataState.ERROR
            }
        }

        private fun locationNote(state: DataState) = when (state) {
            DataState.DENIED -> "未授权精确定位"
            DataState.UNAVAILABLE -> "本次连接未选择显示位置详情"
            else -> "无法确认精确位置权限"
        }

        private fun publish(plan: DbPlan, rows: List<Reading>, state: DataState, note: String,
            failure: DatabaseFailure? = null) {
            val key = "database."+plan.key

            if (showLocationDetails && state != DataState.DENIED && rows.isNotEmpty() &&
                (plan.queries.any { it.location } || plan.fields.values.any { it.location })) {
                val access = locationState()
                if (access != DataState.OK) {
                    publish(key,plan.group,plan.descriptor,emptyList(),access,locationNote(access))
                    return
                }
            }
            publish(key,plan.group,plan.descriptor,rows,state,note,failure)
        }

        private fun publish(key: String, group: String, source: String, received: List<Reading>, state: DataState, note: String,
            failure: DatabaseFailure? = null) {

            val denied = state == DataState.DENIED
            val grantUnknown = failure == DatabaseFailure.PERMISSION_UNCONFIRMED
            val rows = if (denied || grantUnknown) emptyList() else received
            val before = synchronized(staged) {
                if (closed) return
                staged.put(key, rows)
            }.orEmpty()


            val batch = ArrayList<Reading>(maxOf(rows.size, before.size) + 1)
            for (row in rows) batch.add(row)
            if (before.isNotEmpty() && (before.size != rows.size || rows.indices.any { before[it].id != rows[it].id })) {
                val ids = rows.mapTo(HashSet(rows.size * 4 / 3 + 1)) { it.id }
                val now = System.currentTimeMillis()
                for (old in before) {
                    if (old.id !in ids) batch.add(old.copy(value = null, unit = null,
                        state = if (denied || grantUnknown) state else DataState.UNAVAILABLE,
                        observedAtMillis = now, sampledAtMillis = null, valueType = null,
                        detail = when {
                            denied -> "已失去读取权限"
                            grantUnknown -> note
                            else -> "此次查询未返回该记录"
                        }))
                }
            }
            batch.add(Reading("$key.connection","${group}读取状态",group,null,
                state=state,source=source,detail=note).apply { databaseFailure = failure })
            main.post {
                if (closed || active !== this) return@post

                previous[key] = rows
                sink?.invoke(batch)
            }
        }
        private fun databaseGrantFailure(): DatabaseFailure? {
            val result = try {
                app.checkCallingOrSelfPermission(PERMISSION)
            } catch (caught: RuntimeException) {
                ReadTrace.failure(caught)
                return DatabaseFailure.PERMISSION_UNCONFIRMED
            }
            return when (result) {
                PackageManager.PERMISSION_GRANTED -> null
                PackageManager.PERMISSION_DENIED -> DatabaseFailure.PERMISSION_DENIED
                else -> DatabaseFailure.PERMISSION_UNCONFIRMED
            }
        }

        private fun revokeDatabase(note: String, grant: DatabaseFailure? = null) {


            val keys = synchronized(staged) { staged.filterValues { it.isNotEmpty() }.keys }
            if (keys.isEmpty()) return
            val state = grant?.state ?: DataState.DENIED
            for (plan in plans) if ("database."+plan.key in keys)
                publish(plan,emptyList(),state,note,grant)
            for (q in AssistQuery.entries) if (q.id in keys)
                publish(q.id,"紧急辅助配置",q.descriptor,emptyList(),state,note,grant)
        }

        override fun run() {
            if (closed) return

            if (synchronized(staged) { staged.isNotEmpty() })
                databaseGrantFailure()?.let { revokeDatabase(it.note,it) }


            readMetadata()
            if (closed) return
            try {
                val info = try { app.packageManager.getServiceInfo(target,0) }
                catch (caught: SecurityException) {
                    ReadTrace.failure(caught)
                    throw DbRefusal(DatabaseFailure.COMPONENT_CHECK_DENIED)
                }
                val flags = info.applicationInfo.flags
                if (info.packageName != PACKAGE || info.name != target.className ||
                    !info.exported || !info.enabled || !info.applicationInfo.enabled ||
                    flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0 ||
                    info.permission != PERMISSION)
                    throw DbRefusal(DatabaseFailure.COMPONENT_MISMATCH)
                databaseGrantFailure()?.let { failure ->
                    revokeDatabase(failure.note,failure)
                    main.post { finish(failure.state,failure.note,failure) }
                    return
                }
                var completed = 0
                val seen = DbSources()
                for (plan in plans) {
                    if (closed) return
                    val link = Link(target,plan.descriptor)
                    val results = arrayListOf<Reading>()
                    current = link
                    try {
                        renew()
                        val remote = try { link.bind() }
                        catch (caught: SecurityException) {
                            ReadTrace.failure(caught)
                            throw DbRefusal(DatabaseFailure.BIND_DENIED)
                        }
                        if (closed) return
                        if (remote == null) {
                            publish(plan,emptyList(),DatabaseFailure.BIND_UNAVAILABLE.state,DatabaseFailure.BIND_UNAVAILABLE.note,DatabaseFailure.BIND_UNAVAILABLE)
                            continue
                        }
                        val descriptor = try { remote.interfaceDescriptor }
                        catch (caught: SecurityException) {
                            ReadTrace.failure(caught)
                            throw DbRefusal(DatabaseFailure.INTERFACE_CHECK_DENIED)
                        }
                        if (descriptor != plan.descriptor)
                            throw DbRefusal(DatabaseFailure.INTERFACE_MISMATCH)
                        var errors = 0
                        for (query in plan.queries) {
                            val state = locationState()
                            val geo = state == DataState.OK
                            if (!geo) {
                                val label = locationNote(state)
                                if (query.location) {
                                    results += Reading(query.prefix(plan),query.name,plan.group,null,
                                        state=state,source=plan.descriptor,detail="$label，该记录同时包含位置")
                                    continue
                                }
                                if (query.selector == "FIELDS") {
                                    for (f in plan.fields.values.filter { it.location }) {
                                        results += Reading(query.prefix(plan)+"."+f.code,f.label,plan.group,null,
                                            state=state,source=plan.descriptor,detail=label)
                                    }
                                    if (plan.fields.values.all { it.location }) continue
                                }
                            }
                            val inputs = query.instances(plan,seen,guide,tracks,fuelLogLimit,geo)
                            if (inputs.isEmpty()) {
                                val msg = if (query.selector.startsWith("PHONE")) "本次没有可关联的非零设备记录号"
                                    else "仅在指定已知记录号后读取，未枚举猜测值"
                                results += Reading(query.prefix(plan),query.name,plan.group,null,state=DataState.UNAVAILABLE,
                                    source=plan.descriptor,detail=msg)
                            }
                            for (args in inputs) {
                                if (closed) return
                                if (link.disconnected) throw RemoteException()
                                renew()
                                try { results.addAll(transact(remote,plan,query,args,seen)) }
                                catch (caught: SecurityException) {
                                    ReadTrace.failure(caught)
                                    throw DbRefusal(DatabaseFailure.READ_DENIED)
                                }
                                catch (e: RemoteException) { throw e }
                                catch (e: Exception) {
                                    ReadTrace.failure(e)
                                    errors++
                                    val key = query.prefix(plan)
                                    val names = if (query.selector == "FIELDS") args.map { "$key.$it" }
                                        else listOf(if (args.size == 1) key+"."+args.single() else key)
                                    for (name in names) results += Reading(name,query.name,plan.group,null,
                                        state=classify(e),source=plan.descriptor,detail=e.javaClass.simpleName)
                                }
                            }
                        }
                        if (link.disconnected) throw RemoteException()
                        completed++
                        publish(plan,results,DataState.CACHED,"本轮查询完成，协议或解析错误 $errors 项，历史记录可能包含初始值")
                    } catch (e: Exception) {
                        ReadTrace.failure(e)
                        if (e is SecurityException) {
                            databaseGrantFailure()?.let { throw DbRefusal(it) }
                        }
                        if (e is SecurityException || e is RemoteException) {

                            if (plan.key == "Emergency") seen.bluetooth.clear()
                            if (plan.key == "PhoneCoordination") seen.serials.clear()
                        }
                        publish(plan,if (e is RemoteException) emptyList() else results,classify(e),failureNote(e),(e as? DbRefusal)?.failure)
                    } finally {
                        link.cancel()
                        current = null
                    }
                }
                if (closed) return
                databaseGrantFailure()?.let { throw DbRefusal(it) }
                readAssist(seen)
                main.post {
                    finish(if (completed == 0) DataState.UNAVAILABLE else DataState.CACHED,
                        "已完成 "+completed+"/"+plans.size+" 类缓存查询，已解除绑定")
                }
            } catch (e: Exception) {
                ReadTrace.failure(e)
                val note = failureNote(e)
                val failure = (e as? DbRefusal)?.failure
                if (e is SecurityException) {
                    val grant = failure?.takeIf { it == DatabaseFailure.PERMISSION_UNCONFIRMED ||
                        it == DatabaseFailure.PERMISSION_DENIED }
                    revokeDatabase(note,grant)
                }
                main.post { finish(classify(e),note,failure) }
            }
        }
        private fun bindExternal(link: Link): IBinder {
            val component = link.component
            val info = app.packageManager.getServiceInfo(component,0)
            val flags = info.applicationInfo.flags
            if (info.packageName != component.packageName || info.name != component.className ||
                !info.exported || !info.enabled || !info.applicationInfo.enabled ||
                flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0)
                throw SecurityException("Original system component required")
            val permission = info.permission
            if (permission != null && app.checkCallingOrSelfPermission(permission) != PackageManager.PERMISSION_GRANTED)
                throw SecurityException("Original permission required")
            val remote = link.bind() ?: throw RemoteException()
            if (remote.interfaceDescriptor != link.descriptor) throw SecurityException("Descriptor mismatch")
            return remote
        }
        private fun readMetadata() {
            for (queries in MetadataQuery.entries.groupBy { it.descriptor }.values) {
                val sizes = mutableMapOf<Int,Int>()
                if (closed) return
                val first = queries.first()
                val link = Link(ComponentName(first.pkg,first.component),first.descriptor)
                current = link
                try {
                    renew()
                    val remote = bindExternal(link)
                    for (q in queries) {
                        if (closed) return
                        val rows = mutableListOf<Reading>()
                        val arguments = q.arguments(sizes)
                        if (arguments.isEmpty()) {
                            publish(q.id,q.group,q.descriptor,rows,DataState.UNAVAILABLE,q.label+" · 本轮未取得可关联的列表索引")
                            continue
                        }
                        try {
                            for (args in arguments) {
                                if (closed) return
                                if (link.disconnected) throw RemoteException()
                                renew()
                                rows.addAll(metadata(remote,q,args,sizes))
                                if (link.disconnected) throw RemoteException()
                            }
                            val usable = rows.any { it.state == DataState.CACHED }
                            val note = if (usable) "有可用缓存字段；已返回 ${arguments.size} 组，不代表已连网"
                                else "请求已返回，本轮无可用元数据"
                            publish(q.id,q.group,q.descriptor,rows,
                                if (usable) DataState.CACHED else DataState.UNAVAILABLE,q.label+" · "+note)
                        } catch (e: Exception) {
                            ReadTrace.failure(e)
                            if (e is RemoteException || e is SecurityException || link.disconnected) throw e
                            publish(q.id,q.group,q.descriptor,rows,classify(e),q.label+" · "+e.javaClass.simpleName)
                        }
                    }
                } catch (e: Exception) {
                    ReadTrace.failure(e)
                    for (q in queries) publish(q.id,q.group,q.descriptor,emptyList(),classify(e),q.label+" · "+e.javaClass.simpleName)
                } finally { link.cancel(); current = null }
            }
        }
        private fun metadata(remote: IBinder, q: MetadataQuery, args: IntArray, sizes: MutableMap<Int,Int>): List<Reading> {
            check(!closed && FirmwareCompatibility.vendorSupported)
            val request = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                request.writeInterfaceToken(q.descriptor)
                when (q) {
                    MetadataQuery.ONE -> {
                        check(args.size == 2 && args[0] in 0..2 && args[1] in 0..49 && args[1] < sizes.getValue(args[0]))
                        request.writeInt(args[0])
                        request.writeInt(args[1])
                    }
                    MetadataQuery.LIST, MetadataQuery.CURRENT -> {
                        check(args.single() in 0..(if (q == MetadataQuery.LIST) 2 else 1))
                        request.writeInt(args.single())
                    }
                    else -> check(args.isEmpty())
                }
                val loggedRequest = when (q) {
                    MetadataQuery.ONE -> "${q.method}(${args[0]},record_id=redacted)"
                    MetadataQuery.LIST, MetadataQuery.CURRENT -> "${q.method}(${args.single()})"
                    else -> "${q.method}()"
                }
                return ReadTraceBus.rows(q.id, ::classify, mapOf("arg_count" to args.size.toLong()),
                    request = loggedRequest) {
                    q.transact(remote, request, reply)
                    require(reply.dataAvail() in 4..524288)
                    reply.readException()
                    MetadataWire(reply,q,args).decode(sizes)
                }
            } finally { request.recycle(); reply.recycle() }
        }
        private fun readAssist(seen: DbSources) {

            for (q in AssistQuery.entries) {
                if (closed) return
                val group = "紧急辅助配置"
                val ids = if (q == AssistQuery.BLUETOOTH) seen.bluetooth else seen.serials
                if (ids.isEmpty()) {
                    publish(q.id,group,q.descriptor,emptyList(),DataState.UNAVAILABLE,
                        q.label+" · 本次没有可关联的设备记录")
                    continue
                }
                val component = ComponentName(q.pkg,q.component)
                val link = Link(component,q.descriptor)
                current = link
                val rows = mutableListOf<Reading>()
                try {
                    renew()
                    val remote = bindExternal(link)
                    for ([index,key] in ids) {
                        if (closed) return
                        renew()
                        if (link.disconnected) throw RemoteException()
                        databaseGrantFailure()?.let { throw DbRefusal(it) }
                        val result = assistSetting(remote,q,key)
                        if (link.disconnected) throw RemoteException()
                        databaseGrantFailure()?.let { throw DbRefusal(it) }
                        rows += Reading(q.id+"."+index,q.label+" ["+index+"]",group,result.toString(),
                            state=DataState.CACHED,source=q.descriptor+" #"+q.tx,
                            detail="依据本轮 "+q.dbSource+" 的设备位置。false 也可能是默认值、未登记或服务错误",
                            valueType="Boolean")
                    }
                    publish(q.id,group,q.descriptor,rows,DataState.CACHED,q.label+" · 已查询 "+rows.size+" 条")
                } catch (e: Exception) {
                    ReadTrace.failure(e)
                    if (e is DbRefusal) throw e
                    if (e is RemoteException || link.disconnected) rows.clear()
                    publish(q.id,group,q.descriptor,rows,classify(e),q.label+" · "+e.javaClass.simpleName)
                } finally { link.cancel(); current = null }
            }
        }
        private fun assistSetting(remote: IBinder, q: AssistQuery, key: String): Boolean {
            check(!closed && FirmwareCompatibility.vendorSupported && key.isNotEmpty())
            val request = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                request.writeInterfaceToken(q.descriptor)
                request.writeString(key)
                return ReadTraceBus.value(q.id, { DataState.CACHED }, ::classify, mapOf("arg_count" to 1L),
                    request = "${q.method}(device_key=redacted)", response = { "enabled=$it" }) {
                    q.transact(remote, request, reply)
                    require(reply.dataAvail() in 4..32768)
                    reply.readException()
                    require(reply.dataAvail() == 4)
                    when (reply.readInt()) {
                        0 -> false
                        1 -> true
                        else -> error("Unexpected assist setting")
                    }
                }
            } finally { request.recycle(); reply.recycle() }
        }
        private inner class Link(val component: ComponentName, val descriptor: String): ServiceConnection {
            private val connected = CountDownLatch(1)
            private val bound = AtomicBoolean()
            @Volatile private var remote: IBinder? = null
            @Volatile var disconnected = false
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                if (!closed && !disconnected && name == component) remote = service
                connected.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName) {
                disconnected = true
                remote = null
                connected.countDown()
            }
            fun bind(): IBinder? {
                if (closed || !FirmwareCompatibility.vendorSupported) return null
                val accepted = app.bindService(Intent(descriptor).setComponent(component),this,0)
                bound.set(true)
                if (closed || !accepted || !connected.await(3,TimeUnit.SECONDS)) return null
                return remote
            }
            fun cancel() {
                disconnected = true
                connected.countDown()
                if (bound.compareAndSet(true,false)) {
                    try { app.unbindService(this) } catch (caught: RuntimeException) {
                        ReadTrace.failure(caught)

                    }
                }
            }
        }
        private fun transact(remote: IBinder,plan: DbPlan,q: DbQuery,args: IntArray,seen: DbSources): List<Reading> {
            check(!closed && FirmwareCompatibility.vendorSupported)
            val request = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                request.writeInterfaceToken(plan.descriptor)
                when (q.selector) {
                    "NONE" -> check(args.isEmpty())
                    "FIELDS" -> {
                        require(args.isNotEmpty() && args.all { it in plan.fields })
                        request.writeIntArray(args)
                    }
                    "COUNT" -> request.writeString("")
                    "GUIDE" -> request.writeIntArray(args)
                    "TRACK","PHONE_DIAG","PHONE_APP","ML","LOG" -> request.writeInt(args.single())
                    "SHORTCUT" -> { request.writeInt(0); request.writeInt(25) }
                    else -> error("Unsupported database request")
                }
                val loggedRequest = when (q.selector) {
                    "NONE" -> "${q.name}()"
                    "FIELDS" -> "${q.name}([${args.joinToString(",")}])"
                    "COUNT" -> "${q.name}(\"\")"
                    "SHORTCUT" -> "${q.name}(0,25)"
                    "ML" -> "${q.name}(${args.single()})"
                    else -> "${q.name}(selector=${q.selector} count=${args.size})"
                }
                val traceId = q.prefix(plan)
                return ReadTraceBus.rows(traceId, ::classify, mapOf("arg_count" to args.size.toLong()),
                    request = loggedRequest, response = { rows ->
                        if (q.name == "getErrorCode" && q.selector == "NONE" && q.shape == "VALUE" && q.type == "I") {
                            rows.singleOrNull()?.takeIf { it.id == traceId && it.state == DataState.CACHED }
                                ?.value?.toIntOrNull()?.let { "code=$it" } ?: "code=<unavailable>"
                        } else "schema=${q.shape} ${ReadTraceBus.summary(rows)}"
                    }) {
                    q.transact(remote, request, reply)
                    require(reply.dataAvail() in 4..524288)
                    reply.readException()
                    DatabaseWire(reply,plan,q,args,revealIdentifiers,showAudioDetails).decode(seen)
                }
            } finally { request.recycle(); reply.recycle() }
        }
    }
}
