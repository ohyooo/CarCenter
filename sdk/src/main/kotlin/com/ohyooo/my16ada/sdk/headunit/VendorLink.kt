
package com.ohyooo.my16ada.sdk.headunit

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import android.view.TextureView
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.FirmwareCompatibility
import com.ohyooo.my16ada.sdk.My16Ada
import com.ohyooo.my16ada.sdk.ReadTrace
import com.ohyooo.my16ada.sdk.ReadTraceBus
import com.ohyooo.my16ada.sdk.ReadTracePhase
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.ReadingMatcher
import com.ohyooo.my16ada.sdk.audio.AudioEvents
import com.ohyooo.my16ada.sdk.audio.AudioLease
import com.ohyooo.my16ada.sdk.audio.BluetoothListCounts
import com.ohyooo.my16ada.sdk.audio.isNonMainVolumeEvent
import com.ohyooo.my16ada.sdk.reportDetails
import com.ohyooo.my16ada.sdk.transactLogged
import java.lang.ref.WeakReference
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean


internal class VendorLink private constructor(
    private val app: Context,
    private val ep: Endpoint,
    private val coordinator: ScheduledThreadPoolExecutor,
    private val current: () -> Boolean,
    private val publish: (List<Reading>) -> Unit,
    private val location: AtomicBoolean?,
    private val locationDenied: AtomicBoolean,
    private val canReadLocation: () -> Boolean,
    private val showMediaText: Boolean = false
) {
    companion object {
        private const val READ_LIMIT_MS = 8_000L
        private const val TCU_DIAGNOSTICS = "hu.acura.23.event.1"
        private const val TABLE_MARGIN_MS = 1_000L
        private val pairedFormats = setOf(Format.REMOTE, Format.TAG_COUNT, Format.CONNECTED)

        private val currentDeviceFormats = setOf(Format.BT_DEVICES, Format.AVRCP, Format.BT_COUNT)


        private val avConnectionRows = ReadingMatcher(listOf(
            "hu.av.5", "hu.av.7", "hu.av.11", "hu.av.13", "hu.av.20", "hu.av.22",
            "hu.av.26", "hu.av.38", "hu.av.52", "hu.av.63",
            "hu.av.66", "hu.av.67", "hu.av.94", "hu.av.96", "hu.av.97", "hu.av.110", "hu.av.113", "hu.av.144",
            "hu.av.1.event.1", "hu.av.3.event.1", "hu.av.1.event.10", "hu.av.3.event.10",
            "hu.av.131.event.1", "hu.av.133", "hu.av.142", "hu.av.229",
            "hu.av.46", "hu.av.48", "hu.av.50", "hu.av.71", "hu.av.219", "hu.av.220", "hu.av.222",
            "hu.av.1.event.6", "hu.av.3.event.6",
            "hu.av.137", "hu.av.188", "hu.av.203", "hu.av.1.event.5", "hu.av.3.event.5"
        ))


        private val pool = ThreadPoolExecutor(4,4,15L,TimeUnit.SECONDS,ArrayBlockingQueue(96)) { r ->
            Thread(r, "MY16ADA-Remote")
        }.apply { allowCoreThreadTimeOut(true) }
        private val cleanup = ThreadPoolExecutor(2,2,10L,TimeUnit.SECONDS,ArrayBlockingQueue(96)) { r ->
            Thread(r, "MY16ADA-Release")
        }.apply { allowCoreThreadTimeOut(true) }
        fun all(app: Context, coordinator: ScheduledThreadPoolExecutor, current: () -> Boolean,
                publish: (List<Reading>) -> Unit, location: AtomicBoolean?, locationDenied: AtomicBoolean, canReadLocation: () -> Boolean,
                showMediaText: Boolean = false, enableAudio: Boolean = true,
                plans: List<Endpoint> = endpoints()) =
            plans.mapNotNull { if (enableAudio) it else it.withoutAudio() }
                .map { VendorLink(app,it,coordinator,current,publish,location,locationDenied,canReadLocation,showMediaText) }
    }
    private val prefix="hu."+ep.id
    private val component=ComponentName(ep.pkg,ep.component)
    @Volatile private var connection: Connection? = null
    @Volatile private var peer: Peer? = null
    private val known = HashMap<String,Reading>()

    private val locationIds = HashSet<String>()
    private val paired: List<Pair<Query,Int?>> = ep.queries.filter { it.format in pairedFormats }.flatMap { q ->
        if (q.args.isEmpty()) listOf(q to null) else q.args.keys.map { q to it }
    }


    private val connectedQueries = ep.queries.filter { it.format in currentDeviceFormats }
    private val rosterIds: ReadingMatcher? = ep.queries.filter { it.format in pairedFormats || it.format in currentDeviceFormats }
        .takeIf { it.isNotEmpty() }?.let { queries -> ReadingMatcher(queries.map { "$prefix.${it.code}" }) }
    @Volatile private var roster: Any? = if (rosterIds == null) null else Any()


    private val fields=HashMap<String,Set<String>>()
    private fun result(id: String,title: String,state: DataState,note: String,value: String?=null) =
        Reading(id,title,ep.group,value,state=state,source=ep.descriptor,detail=note)
    private fun status(state: DataState,note: String) {
        val value=if (state==DataState.OK) "已连接" else null
        publish(listOf(result("$prefix.state",ep.component.substringAfterLast('.'),state,note,value)))
    }

    private fun post(action: ()->Unit) {
        if (!current()) return
        try { coordinator.execute { if (current()) action() } } catch (caught: RejectedExecutionException) { ReadTrace.failure(caught) }
    }
    private fun Reading.cleared(state: DataState, note: String) =
        copy(value=null, state=state, detail=note, sampledAtMillis=null, valueType=null)

    private fun locationBlockedState() = when {
        location == null -> DataState.UNAVAILABLE
        locationDenied.get() -> DataState.DENIED
        else -> DataState.ERROR
    }

    fun revokeLocation() {
        peer?.removeLocationWatches()
        if (locationIds.isEmpty()) return
        val state = locationBlockedState()
        val note = if (state == DataState.DENIED) "定位授权失效，已清空原厂位置数据" else "定位授权未确认，已清空原厂位置数据"
        val cleared=locationIds.mapNotNull { known.remove(it)?.cleared(state,note) }
        locationIds.clear()
        if (cleared.isNotEmpty()) publish(cleared)
    }



    fun invalidatePlayback() {
        if (ep.id == "av") invalidateBonds(false)
    }

    fun invalidateBonds(denied: Boolean) = invalidateBonds(denied, null)

    private fun invalidateBonds(denied: Boolean, from: Peer?) {
        if (from != null && !from.alive()) return
        if (from == null && ep.id == "av") peer?.audioEvents()?.invalidateBluetooth()
        val matcher = rosterIds ?: return
        val generation = Any()
        roster = generation
        post {
            if (generation !== roster || (from != null && !from.alive())) return@post
            val state = if (denied) DataState.DENIED else DataState.UNAVAILABLE
            val note = when {
                denied -> "蓝牙授权失效"
                ep.id == "av" -> "设备或播放状态变化，请重新读取蓝牙音频能力"
                else -> "蓝牙状态、连接或配对清单发生变化，请手动刷新"
            }
            val removed = ArrayList<Reading>()
            val previous = known.values.iterator()
            while (previous.hasNext()) {
                val row = previous.next()
                if (!matcher.matches(row.id)) continue
                removed.add(row.cleared(state,note))
                previous.remove()
            }
            fields.keys.removeAll { matcher.matches(it) }
            if (removed.isNotEmpty()) publish(removed)
        }
    }


    fun revokePermission(name: String) {
        val bound = connection ?: return
        if (name in bound.required) deny(bound, name)
    }

    private fun deny(bound: Connection, name: String) {
        if (!bound.denied.compareAndSet(false, true)) return
        post {
            if (connection !== bound) return@post
            val cleared = known.values.map { it.cleared(DataState.DENIED, name) }
            known.clear()
            fields.clear()
            locationIds.clear()
            release()
            if (cleared.isNotEmpty()) publish(cleared)
            status(DataState.DENIED, name)
        }
    }

    private fun stale(note: String) {
        if (known.isEmpty()) return


        val gated = connection?.required?.isNotEmpty() == true
        publish(known.values.map {
            if (gated || isCamera || ep.id == "avspeech" || it.callbackReceipt?.hasPayload == false || it.id in locationIds ||
                it.id == TCU_DIAGNOSTICS || it.id.startsWith("$TCU_DIAGNOSTICS.") ||
                rosterIds?.matches(it.id) == true || avConnectionRows.matches(it.id) ||
                (isUnit && (it.id == "hu.unit.53" || it.id.startsWith("hu.unit.31.")))) it.cleared(DataState.UNAVAILABLE,note)
            else when (it.state) {
                DataState.OK, DataState.CACHED -> if (it.value != null) it.copy(state=DataState.CACHED, detail=note)
                    else it.cleared(DataState.UNAVAILABLE, note)
                DataState.WAITING -> it.cleared(DataState.UNAVAILABLE, note)

                else -> it.cleared(it.state, note)
            }
        })
        locationIds.clear()
        known.clear()
    }



    private class Connection(link: VendorLink, val uid: Int, val required: List<String>) : ServiceConnection {
        val denied = AtomicBoolean()
        private val owner=WeakReference(link)
        override fun onServiceConnected(name: ComponentName,binder: IBinder) {
            owner.get()?.connected(this,name,binder)
        }
        override fun onServiceDisconnected(name: ComponentName) {
            owner.get()?.disconnected(this,name)
        }
        fun retire() = owner.clear()
    }

    private fun connected(source: Connection,name: ComponentName,binder: IBinder) = post {
        if (connection!==source || source.denied.get() || name!=component) return@post
        peer?.let {
            it.close()
            if (ep.id == "av") status(DataState.WAITING,"音响服务连接已替换，等待读取")
            stale("原厂服务连接已替换")
        }
        val p=Peer(binder,source)
        peer=p
        p.read()
    }

    private fun disconnected(source: Connection,name: ComponentName) = post {
        if (connection!==source || source.denied.get() || name!=component) return@post
        stale("原厂服务已断开")
        release()
        status(DataState.UNAVAILABLE,"已断开，刷新时重试")
    }

    fun refresh() {
        if (!FirmwareCompatibility.vendorSupported) {
            publish(listOf(FirmwareCompatibility.unsupported("$prefix.state",ep.component.substringAfterLast('.'),ep.group)))
            return
        }
        val old=peer
        if (old!=null) { old.read(); return }
        if (connection!=null || !current()) return
        try {
            val service=app.packageManager.getServiceInfo(component,0)
            val ai=service.applicationInfo
            if (!service.enabled || !ai.enabled || !service.exported || service.packageName!=ep.pkg ||
                service.name!=ep.component || (ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))==0) {
                status(DataState.UNSUPPORTED,"目标不是可访问的系统服务")
                return
            }
            val required=listOfNotNull(ep.permission,service.permission).filter { it.isNotBlank() }.distinct()
            val denied=required.firstOrNull { !app.allows(it) }
            if (denied!=null) { status(DataState.DENIED,denied); return }
            val next=Connection(this,ai.uid,required)

            val action=if (ep.id=="whitelist") ep.descriptor.replace(".IWhitelistApService",".IWhiteListApService") else ep.descriptor
            var bound=false
            try {
                bound=app.bindService(Intent(action).setComponent(component),next,0)
            } finally {
                if (!bound) {
                    next.retire()
                    try { app.unbindService(next) } catch (caught: RuntimeException) { ReadTrace.failure(caught) }
                }
            }
            if (!bound) {
                status(DataState.UNAVAILABLE,"无法绑定已运行服务")
                return
            }
            connection=next
            status(DataState.WAITING,"等待原厂服务")
            coordinator.schedule({
                if (current() && connection===next && !next.denied.get() && peer==null) {
                    release()
                    status(DataState.UNAVAILABLE,"绑定等待超时，未主动启动服务")
                }
            },4000,TimeUnit.MILLISECONDS)
        } catch (caught: PackageManager.NameNotFoundException) {
            ReadTrace.failure(caught)
            status(DataState.UNAVAILABLE,"未安装、已停用或系统不可见")
        } catch (caught: SecurityException) {
            ReadTrace.failure(caught)
            status(DataState.DENIED,"系统拒绝绑定")
        } catch (e: RuntimeException) {
            ReadTrace.failure(e)
            status(DataState.ERROR,e.javaClass.simpleName)
        }
    }
    fun audioLease(): AudioLease? {
        if (ep.id != "av") return null
        val p = peer ?: return null
        val events = p.audioEvents()
        return AudioLease(p.binder, ep.descriptor, events) {
            p.alive() && p.audioEvents() === events
        }
    }

    fun auxiliaryLease(): AudioLease? {
        if (!isUnit) return null
        val p = peer ?: return null
        val events = p.audioEvents() ?: return null
        return AudioLease(p.binder, ep.descriptor, events) {
            p.alive() && p.audioEvents() === events
        }
    }

    fun checkPreview(camera: My16Ada.Camera, turn: Boolean, result: (Boolean) -> Unit) {
        val p = peer
        if (!isCamera || p == null) return result(false)
        try {
            pool.execute {
                val allowed = try {
                    p.canPreview(turn) && p.cameraConnected(camera.id) == true && p.alive()
                } catch (_: Exception) {
                    false
                }
                result(allowed)
            }
        } catch (_: RejectedExecutionException) {
            result(false)
        }
    }

    val isCamera get() = ep.id == "camera"

    fun preview(
        camera: My16Ada.Camera, target: android.view.View, power: Boolean,
        turnActive: (() -> Boolean)?, report: (CameraPreview, My16Ada.PreviewState?) -> Unit): CameraPreview? {
        val p = peer ?: return null
        if (!isCamera || !p.alive() || (target as? TextureView)?.surfaceTextureListener != null) return null
        if (turnActive != null && (power || camera != My16Ada.Camera.REAR_WIDE)) return null
        val supply: ((Boolean) -> Boolean)? = if (power) { on -> p.cameraPower(camera.id, on) } else null
        val setView = if (camera == My16Ada.Camera.REAR_WIDE) p::setRearView else null
        return CameraPreview(app, target, camera.source, { p.cameraConnected(camera.id) },
            { monitoring -> p.canPreview(turnActive != null, monitoring) && turnActive?.invoke() != false },
            p::cameraIdle, supply, setView, report)
    }

    val isUnit get() = ep.id=="unit"
    fun measure(trace: ReadTrace?) {
        if (!isUnit) return
        if (!FirmwareCompatibility.vendorSupported) {
            trace?.report("hu.unit.8", ReadTracePhase.NOT_SENT, 0L, DataState.UNSUPPORTED)
            publish(listOf(FirmwareCompatibility.unsupported("hu.unit.8","主板温度",ep.group)))
            return
        }
        val p=peer
        if (p==null) {
            trace?.report("hu.unit.8", ReadTracePhase.NOT_SENT, 0L, DataState.UNAVAILABLE)
            publish(listOf(result("hu.unit.8","主板温度",DataState.UNAVAILABLE,"车机服务尚未连接")))
        } else p.measure(trace)
    }



    fun retireListeners() { peer?.close() }

    fun release() {
        val old=peer
        peer=null
        old?.close()
        val bound=connection
        connection=null
        bound?.retire()
        if (bound!=null) try { app.unbindService(bound) } catch (caught: RuntimeException) { ReadTrace.failure(caught) }
    }

    private class Callback(target: Peer, val watch: Watch) : Binder() {
        private val owner = WeakReference(target)
        val navigationSeen = AtomicBoolean()
        @Volatile var registeredAt = 0L
        @Volatile var measurementSentAt = 0L
        private var tcuToken: Any? = null
        private var tcu: TcuDiagnosticStream? = null
        fun diagnostics(token: Any?): TcuDiagnosticStream {
            if (token !== tcuToken) {
                tcuToken = token
                tcu = null
            }
            return tcu ?: TcuDiagnosticStream().also { tcu = it }
        }
        fun retire() = owner.clear()
        fun attached() = owner.get() != null

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(watch.callback); return true
            }
            val arrival = SystemClock.elapsedRealtime()
            val peer = owner.get() ?: return false
            if (getCallingUid() != peer.uid) return false
            return peer.receive(this, code, data, reply, flags, arrival)
        }
    }

    private inner class Peer(val binder: IBinder,private val source: Connection) {
        val uid = source.uid
        private val audioEvents = if (ep.id == "av" || isUnit) AudioEvents() else null
        private val running=AtomicBoolean()
        @Volatile private var closed=false
        private val registrations=HashMap<Watch,Callback>()
        private val unitDevices: Set<String> = if (!isUnit) emptySet() else ep.queries.firstOrNull { it.code == 31 }
            ?.args?.keys?.mapTo(linkedSetOf()) { "hu.unit.31.$it" }.orEmpty()
        @Volatile private var readTokens: Map<String, Any> = emptyMap()
        private val watchIds=ep.watches.mapTo(HashSet()) { "$prefix.${it.add}" }
        private val objectQueries=ep.queries.filterNot {
            when (it.format) {
                Format.INT,Format.LONG,Format.BOOL,Format.STRING,Format.RADIO_OPTION,
                Format.TABLE,Format.BT_COUNT,Format.COLOR,Format.DICT -> true
                else -> false
            }
        }.associateBy { it.code }


        private val displayScopes: List<String> = if (ep.id != "av") emptyList() else
            listOf("hu.av.46", "hu.av.50", "hu.av.219") +
                objectQueries[48]?.args?.keys.orEmpty().map { "hu.av.48.$it" }
        fun audioEvents() = synchronized(registrations) {
            val registration = if (isUnit) 2 else 1
            audioEvents?.takeIf { registrations.keys.any { watch -> watch.add == registration } }
        }
        private var initialized=false
        private var policyOffset=0
        private var tableOffset=0
        private var readStartedMs=0L

        private var queuedAt: Long? = null
        private var mayFollow = false
        private val measuring=AtomicBoolean()
        @Volatile private var once: Callback? = null
        fun alive() = !closed && !source.denied.get() && current() && peer===this
        private fun objectKey(key: String): String? {
            val local = key.removePrefix("$prefix.")
            val tx = local.substringBefore('.').toIntOrNull() ?: return null
            if (".event." in local) return "$prefix.$tx.event." + local.substringAfter(".event.").substringBefore('.')
            val query = objectQueries[tx] ?: return null
            return if (query.args.isEmpty()) "$prefix.$tx"
                else "$prefix.$tx." + local.substringAfter('.').substringBefore('.')
        }



        private fun invalidateUnit(watch: Int, rows: List<Reading>?) {
            val affected: Collection<String> = if (watch == 5) listOf("hu.unit.53", "hu.unit.31.5") else {
                val type = rows?.takeIf { it.size == 2 && it[1].state == DataState.OK }?.firstOrNull()
                    ?.takeIf { it.id == "hu.unit.2.event.1.0" && it.state == DataState.OK }
                    ?.value?.toIntOrNull()
                if (type == null || type !in 0..30) unitDevices
                else {
                    val key = "hu.unit.31.$type"
                    if (key !in unitDevices) return
                    listOf(key)
                }
            }
            invalidateReadings(affected, "原厂外设状态变化，等待重新读取")
        }

        private fun invalidateDictionary(rows: List<Reading>?) {



            val type = rows?.takeIf { it.size == 2 && it[1].id == "hu.avspeech.16.event.1.2" &&
                it[1].state == DataState.OK }?.firstOrNull()
                ?.takeIf { it.id == "hu.avspeech.16.event.1.0" && it.state == DataState.OK }
                ?.value?.toIntOrNull()
            val affected = when (type) {
                1, 2 -> listOf("hu.avspeech.1.0", "hu.avspeech.1.$type")
                else -> listOf("hu.avspeech.1.0", "hu.avspeech.1.1", "hu.avspeech.1.2")
            }
            invalidateReadings(affected, "原厂词典状态变化，等待重新读取")
        }





        private fun invalidateSound(watch: Int, rows: List<Reading>?) {
            val type = rows?.getOrNull(1)?.takeIf {
                it.id == "hu.av.$watch.event.5.1" && it.state == DataState.OK
            }?.value?.toIntOrNull()
            val affected = when (type) {



                0 -> if (isNonMainVolumeEvent(watch, rows)) return else listOf("hu.av.26")
                1 -> listOf("hu.av.26")
                3 -> listOf("hu.av.20.0")
                5 -> listOf("hu.av.63")
                8 -> listOf("hu.av.144")
                null -> listOf("hu.av.20.0", "hu.av.26", "hu.av.63", "hu.av.144")
                else -> return
            }
            invalidateReadings(affected, "原厂声音状态变化，等待重新读取")
        }




        private fun invalidatePlaybackReadings(code: Int, rows: List<Reading>) {
            if (code == 1) {
                val power = rows.singleOrNull() ?: return
                if (power.id != "hu.av.1.event.1.0" || power.state != DataState.OK || power.value != "false") return
            } else {
                if (code != 2 || rows.size != 3) return
                fun field(index: Int) = rows[index].takeIf {
                    it.id == "hu.av.1.event.2.$index" && it.state == DataState.OK
                }?.value?.toIntOrNull()


                when (field(0) ?: return) {
                    in 0..2, 10, 11, in 14..24, 27, 29, 30, in 35..40, in 42..45, 80, 83, 84 -> Unit
                    else -> return
                }
                when (field(1)) { 0, 2, 3 -> Unit; else -> return }
                val reason = field(2) ?: return
                if (reason !in 0..9 && reason != 254) return
            }


            val scopes = if (code == 2) listOf("hu.av.38", "hu.av.142", "hu.av.229") else listOf("hu.av.38")
            invalidateReadings(scopes, "播放状态变化，等待重新读取")
        }




        private fun retireMediaReports(devicesChanged: Boolean = false) {
            invalidateBonds(false, this)


            val scopes = if (devicesChanged) listOf("hu.av.66", "hu.av.133", "hu.av.142", "hu.av.229")
                else listOf("hu.av.66")
            invalidateReadings(scopes, "设备或播放状态变化，等待重新读取")
        }



        private fun invalidateBrowsing(watch: Int, rows: List<Reading>) {
            if (rows.size < 3 || rows[0].value != "19") return
            val root = "hu.av.$watch.event.15"
            if (rows[0].id == "$root.source" && rows[0].state == DataState.OK &&
                rows[1].id == "$root.type" && rows[1].state == DataState.OK && rows[1].value == "19" &&
                rows[2].id == "$root.UpdateBrowsingStatus" && rows[2].state == DataState.OK && rows[2].value == "true")
                invalidateReadings(listOf("hu.av.108.1", "hu.av.108.2"), "蓝牙浏览状态发生变化，等待重新读取")
        }



        private fun invalidateLists(watch: Int, rows: List<Reading>) {
            if (rows.size != 6) return
            val root = "hu.av.$watch.event.16"
            fun matches(index: Int, key: String) = rows[index].id == "$root.$key" &&
                rows[index].state == DataState.OK
            if (!matches(0, "0") || !matches(1, "1") ||
                !matches(2, "2") || rows[2].value != "255" ||
                !matches(3, "3") || !matches(4, "parameters.present") || rows[4].value != "false") return
            val source = rows[0].value?.toIntOrNull() ?: return
            val kind = rows[1].value?.toIntOrNull() ?: return
            val status = rows[3].value
            if (source == BluetoothListCounts.SOURCE) {


                val counts = BluetoothListCounts.invalidatedBy(kind, status)
                if (counts.isNotEmpty()) invalidateReadings(counts, "蓝牙列表已变化，等待重新读取")
                return
            }
            if (status != "0" || (kind != 6 && kind != 44)) return
            if (source != 0 && source != 1 && !(source == 11 && kind == 6)) return
            val selector = source * 100 + kind
            val query = objectQueries[110] ?: return
            if (query.format != Format.STATIONS || selector !in query.args) return
            invalidateReadings(listOf("hu.av.110.$selector"), "该波段的电台列表已变化，等待重新读取")
        }

        private fun invalidateReadings(affected: Collection<String>, note: String) {
            val token = Any()
            synchronized(this) {
                if (!alive()) return
                readTokens = readTokens + affected.associateWith { token }

                post {
                    if (!alive()) return@post
                    val current = readTokens
                    val removed = ArrayList<Reading>()
                    for (scope in affected) {
                        if (current[scope] !== token) continue
                        for (id in fields.remove(scope) ?: setOf(scope)) {
                            known.remove(id)?.let { removed += it.cleared(DataState.UNAVAILABLE, note) }
                        }
                    }
                    if (removed.isNotEmpty()) publish(removed)
                }
            }
        }




        private fun currentRows(rows: List<Reading>, tokens: Map<String, Any>?): List<Reading> {
            val current = readTokens
            if (tokens == null || tokens === current) return rows
            return rows.filter {
                val scope = objectKey(it.id) ?: it.id
                tokens[scope] === current[scope]
            }
        }

        private fun batch(rows: List<Reading>, includesLocation: Boolean = false, callback: Callback? = null,
                          pairing: Any? = null, tokens: Map<String, Any>? = null) {
            if (rows.isEmpty() || !alive()) return
            post {
                if (!alive() || (callback != null && !callback.attached())) return@post
                if (includesLocation && !canReadLocation()) return@post
                if (pairing != null && pairing !== roster) return@post
                if (acceptReply()) {
                    if (mayFollow && callback == null &&
                        rows.any { it.state == DataState.DENIED || it.state == DataState.ERROR }) mayFollow = false


                    val before = readTokens
                    val eligible = currentRows(rows, tokens)
                    val scopes=HashMap<String,MutableSet<String>>()
                    for (row in eligible) {
                        val scope=objectKey(row.id) ?: continue
                        scopes.getOrPut(scope) { HashSet() }.add(row.id)
                    }
                    val gone=ArrayList<Reading>()
                    for ([scope,ids] in scopes) {
                        val previous=fields.put(scope,ids) ?: continue
                        for (id in previous) {
                            if (id in ids) continue
                            val old=known.remove(id)
                            locationIds.remove(id)
                            gone += old?.cleared(DataState.UNAVAILABLE,"当前对象未返回该字段")
                                ?: result(id,id,DataState.UNAVAILABLE,"重连后未再返回该字段")
                        }
                    }


                    val fresh=eligible.filterNot { it.state==DataState.WAITING && it.id in watchIds &&
                        it.id!="hu.unit.8" && known[it.id]?.state==DataState.OK }


                    if (!alive() || (includesLocation && location?.get() != true) || (pairing != null && pairing !== roster)) {
                        if (gone.isNotEmpty()) publish(gone)
                        return@post
                    }

                    val accepted = if (before === readTokens) fresh else currentRows(fresh, tokens)
                    for (row in accepted) {
                        known[row.id]=row
                        if (includesLocation) locationIds.add(row.id) else locationIds.remove(row.id)
                    }
                    if (gone.isNotEmpty() || accepted.isNotEmpty()) publish(gone+accepted)
                }
            }
        }


        private fun inTime() = SystemClock.elapsedRealtime() - readStartedMs < READ_LIMIT_MS
        private fun acceptReply() = alive() && (!running.get() || inTime())

        private fun reading() = running.get() && inTime() && alive()

        private fun expireRead() {
            if (!alive() || !running.compareAndSet(true,false)) return
            stale("原厂服务应答超时")
            release()
            status(DataState.ERROR,"读取已超过 8 秒，已忽略迟到结果，可手动刷新重连")
        }

        fun read(requestedAt: Long? = null) {
            if (!alive()) return
            val now = SystemClock.elapsedRealtime()
            if (!running.compareAndSet(false,true)) {
                if (!inTime()) { expireRead(); return }
                if (queuedAt == null)
                    status(DataState.WAITING, "正在读取，重复刷新已合并")
                queuedAt = now
                return
            }
            queuedAt = null


            mayFollow = requestedAt == null && ep.id != "whitelist"
            readStartedMs = requestedAt ?: now
            val remaining = READ_LIMIT_MS - (now - readStartedMs)
            if (remaining <= 0L) {
                running.set(false)
                status(DataState.UNAVAILABLE, "合并刷新已超时，未追加查询")
                return
            }
            val timer=coordinator.schedule({ expireRead() },remaining,TimeUnit.MILLISECONDS)
            try {
                pool.execute {
                    var completed: String? = null
                    var deferred = false
                    try {
                        if (!reading()) return@execute


                        for (name in source.required) {
                            if (!reading()) return@execute
                            if (app.checkPermission(name, Process.myPid(), Process.myUid()) != PackageManager.PERMISSION_GRANTED) {
                                deny(source, name)
                                return@execute
                            }
                        }
                        if (!reading()) return@execute
                        if (binder.interfaceDescriptor!=ep.descriptor) throw SecurityException("descriptor")
                        if (!initialized) {
                            for (watch in ep.watches) {
                                if (!reading()) return@execute
                                if (isUnit && watch.add==8) continue
                                if (watch.needsLocation() && !canReadLocation()) {
                                    val state = locationBlockedState()
                                    batch(listOf(result(prefix+"."+watch.add,watch.callback.substringAfterLast('.'),state,
                                        if (state == DataState.ERROR) "定位授权未确认，未登记位置订阅"
                                        else "位置订阅需开启位置详情并具有精确位置权限，默认不登记")))
                                    continue
                                }
                                if (!reading()) return@execute
                                subscribe(watch)
                            }
                            initialized=true
                        }
                        if (ep.id=="whitelist") {
                            readPolicies()
                            completed = "仅以本机已安装的版本查询白名单条目"
                            return@execute
                        }


                        val playback = roster
                        val tokens = if (isUnit || ep.id == "avspeech" || ep.id == "av")
                            synchronized(this@Peer) { readTokens } else null
                        var buffer=ArrayList<Reading>()
                        for (q in ep.queries) {
                            if (!reading()) return@execute
                            if (q.isAdjustmentTable(ep.id)) continue
                            if (q.format in currentDeviceFormats) {
                                if (q === connectedQueries.first()) {
                                    val generation = requireNotNull(if (ep.id == "av") playback else roster)
                                    if (generation === roster)
                                        batch(bluetoothSnapshot(generation),pairing=generation,tokens=tokens)
                                }
                                continue
                            }
                            if (q.format in pairedFormats) {
                                if (q === paired.first().first) {
                                    val generation = requireNotNull(roster)
                                    batch(bonded(generation),pairing=generation)
                                }
                                continue
                            }
                            val selectors: Iterable<Int?> = if (q.args.isEmpty()) listOf(null) else q.args.keys
                            for (arg in selectors) {
                                if (!reading()) return@execute
                                if ((q.needsLocation(arg) || q.includesLocation()) && canReadLocation()) {

                                    batch(query(q,arg,withLocation=true), includesLocation=true)
                                } else if (ep.id == "av" && q.code == 79 && arg == 0) {


                                    var setting: Reading? = null
                                    try {
                                        val rows = query(q,arg)
                                        setting = rows.singleOrNull()
                                        buffer.addAll(rows)
                                    } finally {
                                        audioEvents?.onPsSetting(if (acceptReply()) setting else null)
                                    }
                                } else buffer.addAll(query(q,arg))
                                if (buffer.size>=48) { batch(buffer, tokens=tokens); buffer=ArrayList() }
                            }
                        }
                        batch(buffer, tokens=tokens)
                        if (ep.id == "av") deferred = !readAdjustmentTables(tokens)
                        completed = if (deferred) "本次未读完显示与音量调整表，手动刷新可从未读项继续"
                            else "已核对系统组件与接口描述符，单项可用性见各字段"
                    } catch (e: Exception) {
                        ReadTrace.failure(e)
                        post {
                            if (acceptReply()) {
                                stale("服务读取中断")
                                release()
                                status(if (e is SecurityException) DataState.DENIED else DataState.ERROR,e.javaClass.simpleName)
                            }
                        }
                    } finally {
                        val note = completed
                        post {
                            timer.cancel(false)
                            if (!reading()) { expireRead(); return@post }
                            running.set(false)
                            val pending = queuedAt
                            queuedAt = null
                            if (note != null) {
                                if (!deferred && mayFollow && pending != null) read(pending)
                                else status(DataState.OK,note)
                            }
                        }
                    }
                }
            } catch (caught: RejectedExecutionException) {
                ReadTrace.failure(caught)
                running.set(false)
                timer.cancel(false)
                status(DataState.UNAVAILABLE,"远程读取队列已满")
            }
        }



        private fun readAdjustmentTables(tokens: Map<String, Any>?): Boolean {
            val start = tableOffset
            var buffer = ArrayList<Reading>()
            parts@ for (part in 0..(if (start == 0) 0 else 1)) {
                var slot = 0
                for (q in ep.queries) {
                    if (!q.isAdjustmentTable(ep.id)) continue
                    for (arg in q.args.keys) {
                        val index = slot++
                        if (part == 0 && index < start) continue
                        if (part == 1 && index >= start) break@parts
                        if (!reading()) return false
                        if (SystemClock.elapsedRealtime() - readStartedMs >= READ_LIMIT_MS - TABLE_MARGIN_MS) {
                            tableOffset = index
                            batch(buffer, tokens=tokens)
                            return false
                        }
                        buffer.addAll(query(q,arg))
                        if (buffer.size >= 48) { batch(buffer, tokens=tokens); buffer = ArrayList() }
                    }
                }
            }
            batch(buffer, tokens=tokens)
            tableOffset = 0
            return true
        }

        private fun readPolicies() {
            val listQuery=ep.queries.single { it.code==6 }
            val names=query(listQuery,null)
            batch(names)
            val installed=linkedMapOf<String,Int>()
            val packageNamePattern=Regex("[a-zA-Z][a-zA-Z0-9_]*(?:[.][a-zA-Z][a-zA-Z0-9_]*)+")
            val candidates=names.filter { it.id.startsWith("hu.whitelist.6.packages.") && it.valueType=="String" }
                .mapNotNull { it.value }.distinct().sorted()
            for (name in (listOf(app.packageName)+candidates).distinct()) {
                if (!reading()) return
                if (name.length>255 || !packageNamePattern.matches(name)) continue
                try {
                    installed[name]=app.packageManager.getPackageInfo(name,0).versionCode
                } catch (caught: PackageManager.NameNotFoundException) { ReadTrace.failure(caught) } catch (caught: SecurityException) { ReadTrace.failure(caught) }
            }
            val items=installed.entries.toList()
            val start=if (policyOffset in items.indices) policyOffset else 0
            val page=items.drop(start).take(128)
            policyOffset=if (start+page.size<items.size) start+page.size else 0
            batch(listOf(result("hu.whitelist.page","白名单查询页",DataState.OK,
                "本机可见且已安装的白名单包，另含当前应用。每次刷新最多 128 包。",
                if (items.isEmpty()) "0" else (start+1).toString()+"–"+(start+page.size)+" / "+items.size)))
            for (q in ep.queries.filter { it.code!=6 }) {
                val results=ArrayList<Reading>()
                for ([name,version] in page) {
                    if (!reading()) return
                    results.addAll(query(q,null,name to version))
                }
                if (results.isEmpty()) results+=result("$prefix."+q.code,q.label,DataState.UNAVAILABLE,"没有可用版本")
                batch(results)
            }
        }

        private inline fun <T> hftRead(name: String, request: String = "args=[]", noinline state: (T) -> DataState,
                                   noinline response: (T) -> String?, read: () -> T): T =
            if (ep.id != "hft") read() else ReadTraceBus.value("$name.hft", state,
                classify = { if (it is SecurityException) DataState.DENIED else DataState.ERROR },
                request = request, response = response, execute = read)

        private fun hftAdapter(): BluetoothAdapter? = hftRead("android.api.BluetoothAdapter.getDefaultAdapter",
            state = { if (it == null) DataState.UNAVAILABLE else DataState.CACHED },
            response = { if (it == null) "null" else "adapter=present" }) { BluetoothAdapter.getDefaultAdapter() }

        private fun hftState(adapter: BluetoothAdapter): Int = hftRead("android.api.BluetoothAdapter.getState",
            state = { if (it in BluetoothAdapter.STATE_TURNING_ON..BluetoothAdapter.STATE_TURNING_OFF)
                DataState.CACHED else DataState.UNAVAILABLE }, response = { it.toString() }) { adapter.state }

        private fun bluetoothSnapshot(generation: Any): List<Reading> {
            fun failure(q: Query, state: DataState, note: String) = q.args.keys.map { arg ->
                result("$prefix.${q.code}.$arg",q.label,state,note)
            }
            fun failedBatch(state: DataState, note: String) =
                connectedQueries.flatMap { failure(it,state,note) }


            fun ready(adapter: BluetoothAdapter) = if (ep.id == "av")
                adapter.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothProfile.STATE_CONNECTED
            else hftState(adapter) == BluetoothAdapter.STATE_ON
            try {
                if (!app.allows(Manifest.permission.BLUETOOTH)) throw SecurityException()
                val adapter=hftAdapter()
                if (!reading() || generation !== roster) return emptyList()
                if (adapter == null || !ready(adapter))
                    return failedBatch(DataState.UNAVAILABLE, if (ep.id == "av")
                        "未确认 A2DP 连接，未读取蓝牙音响缓存" else "蓝牙未就绪，未读取连接相关数据")
                val rows=ArrayList<Reading>()
                for (q in connectedQueries) {
                    val start = rows.size
                    for (selector in q.args.keys) {
                        if (!app.allows(Manifest.permission.BLUETOOTH)) throw SecurityException()
                        if (!reading() || generation !== roster) return emptyList()
                        val reply = query(q,selector)
                        if (q.format == Format.AVRCP) {

                            val row = reply.singleOrNull()
                            if (row?.state != DataState.OK) {
                                rows.subList(start,rows.size).clear()
                                rows.addAll(failure(q,row?.state ?: DataState.INVALID,"蓝牙音频能力回复不完整，已丢弃整组"))
                                break
                            }
                        }
                        rows.addAll(reply)
                    }
                }
                if (!reading() || generation !== roster) return emptyList()
                if (!app.allows(Manifest.permission.BLUETOOTH)) throw SecurityException()
                if (!ready(adapter))
                    return failedBatch(DataState.UNAVAILABLE,"蓝牙连接状态变化，丢弃本轮连接相关数据")
                if (!app.allows(Manifest.permission.BLUETOOTH)) throw SecurityException()
                return rows
            } catch (caught: SecurityException) {
                ReadTrace.failure(caught)
                return failedBatch(DataState.DENIED,Manifest.permission.BLUETOOTH)
            } catch (e: RuntimeException) {
                ReadTrace.failure(e)
                return failedBatch(DataState.ERROR,e.javaClass.simpleName)
            }
        }



        private fun bonded(generation: Any): List<Reading> {
            fun key(q: Query, arg: Int?) = prefix+"."+q.code+(arg?.let { ".$it" } ?: "")
            fun failure(state: DataState, note: String) = paired.map { [q,arg] ->
                result(key(q,arg),q.label,state,note)
            }
            try {
                if (!app.allows(Manifest.permission.BLUETOOTH)) throw SecurityException()
                val adapter=hftAdapter()
                if (adapter == null || hftState(adapter) != BluetoothAdapter.STATE_ON)
                    return failure(DataState.UNAVAILABLE,"蓝牙未就绪，未读取设备")
                val devices=hftRead("android.api.BluetoothAdapter.getBondedDevices",
                    state = { if (it.isNullOrEmpty()) DataState.UNAVAILABLE else DataState.CACHED },
                    response = { it?.let { devices -> "count=${devices.size};devices=<omitted>" } ?: "null" }) {
                    adapter.bondedDevices
                }?.sortedBy { it.address }
                    ?: return failure(DataState.UNAVAILABLE,"系统未返回配对清单")
                if (devices.isEmpty()) return failure(DataState.UNAVAILABLE,"无可见的已配对设备")
                val rows=ArrayList<Reading>()
                for ([i,device] in devices.take(32).withIndex()) {
                    val address=device.address
                    for ([q,arg] in paired) {
                        if (!reading() || generation !== roster) return emptyList()
                        if (!BluetoothAdapter.checkBluetoothAddress(address) ||
                            hftRead("android.api.BluetoothDevice.getBondState", request = "device=<omitted>",
                                state = { if (it == BluetoothDevice.BOND_BONDED || it == BluetoothDevice.BOND_BONDING)
                                    DataState.CACHED else DataState.UNAVAILABLE }, response = { it.toString() }) {
                                device.bondState
                            } != BluetoothDevice.BOND_BONDED)
                            return failure(DataState.UNAVAILABLE,"无法确认设备仍已配对，丢弃本轮结果")
                        if (!reading() || generation !== roster) return emptyList()
                        rows.addAll(query(q,arg,bondedDevice=i to address))
                    }
                }
                if (!app.allows(Manifest.permission.BLUETOOTH)) throw SecurityException()
                if (hftState(adapter) != BluetoothAdapter.STATE_ON)
                    return failure(DataState.UNAVAILABLE,"蓝牙状态变化，丢弃本轮结果")
                if (devices.size>32) for ([q,arg] in paired)
                    rows+=result(key(q,arg)+".limit",q.label,DataState.UNSUPPORTED,
                        "已配对 "+devices.size+" 个，本次只读 32 个")
                return rows
            } catch (caught: SecurityException) {
                ReadTrace.failure(caught)
                return failure(DataState.DENIED,Manifest.permission.BLUETOOTH)
            } catch (e: RuntimeException) {
                ReadTrace.failure(e)
                return failure(DataState.ERROR,e.javaClass.simpleName)
            }
        }

        private fun query(q: Query,arg: Int?,policy: Pair<String,Int>?=null,
                          bondedDevice: Pair<Int,String>?=null,withLocation: Boolean=false): List<Reading> {
            val suffix=(if (policy!=null) "."+policy.first else if (arg==null) "" else ".$arg")+
                (bondedDevice?.let { "."+it.first } ?: "")
            val name=q.label + (bondedDevice?.let { " · 设备 "+(it.first+1) } ?: "") + if (policy!=null) " · "+policy.first+" v"+policy.second else if (arg==null) "" else " · "+q.args[arg]
            val source=ep.descriptor+" #"+q.code+" "+q.method+"("+(arg ?: "")+")"
            val payload=VendorPayload(prefix+"."+q.code+suffix,name,ep.group,source,
                q.isCached(ep.id),
                showLocationDetails=withLocation,showMediaText=showMediaText)





            val restriction = when (ep.id) {
                "av" -> com.ohyooo.my16ada.sdk.avQueryRestriction(q.code)
                "avspeech" -> com.ohyooo.my16ada.sdk.avSpeechReadLimit(q.code)
                else -> null
            }
            fun skipped(state: DataState, reason: String): List<Reading> {
                ReadTraceBus.report("$prefix.${q.code}", ReadTracePhase.NOT_SENT, 0L, state,
                    request = "${q.method} tx=${q.code}", response = reason)
                return listOf(payload.failure(state, reason))
            }
            if (restriction != null) return skipped(DataState.UNAVAILABLE, restriction)

            if (ep.id == "av" && q.code == 9 &&
                (q.format != Format.LAST_RADIO || arg == null || !com.ohyooo.my16ada.sdk.avSelectorEnabled(q.code, arg)))
                return skipped(DataState.UNSUPPORTED,"仅读取三档收音机保存参数，未调用此音源")

            if (ep.id == "av" && q.code == 109 &&
                (q.format != Format.MEDIA || arg == null || !com.ohyooo.my16ada.sdk.avSelectorEnabled(q.code, arg)))
                return skipped(DataState.UNAVAILABLE,
                    if (arg == 2 || arg == 10) "原厂读取可异步访问 USB 媒体或封面，未调用；仅使用已获许可的主屏数值回报"
                    else "此音源不在显示数据读取范围内，未调用")

            if (ep.id == "av" && q.code == 188 &&
                (q.format != Format.INT || arg == null || !com.ohyooo.my16ada.sdk.avSelectorEnabled(q.code, arg)))
                return skipped(DataState.UNAVAILABLE,
                    if (arg == 1 || arg == 14) "原厂服务可能重试约 20 秒，批量刷新未调用"
                    else "此音量类型未列入可批量读取的范围，未调用")
            if (q.needsLocation(arg) && (!withLocation || location?.get() != true)) {
                val state = locationBlockedState()
                return skipped(state, if (state == DataState.ERROR) "定位授权未确认，未查询该位置字段"
                    else "位置详情未开启或未获授权，未查询该位置字段")
            }
            if (!reading()) return emptyList()
            val trace = ReadTraceBus.trace
            val traceId = "$prefix.${q.code}"
            val request = if (trace != null) {
                val args = if (policy != null || bondedDevice != null) "args=<redacted>"
                    else queryTraceRequest(ep.id, q, arg)
                "${q.method} tx=${q.code} $args"
            } else null
            var started = 0L
            val rows = try {
                call(query = q, encode = { data ->
                    when (q.format) {
                        Format.APP_POLICY -> {
                            if (q.code==6) {
                                data.writeString(null)
                                data.writeInt(1)
                            } else {
                                data.writeString(requireNotNull(policy).first)
                                data.writeInt(policy.second)
                            }
                        }
                        Format.MAIL_STATE -> data.writeInt(0)
                        Format.BT_DEVICES -> data.writeInt(requireNotNull(arg))
                        Format.TAG_COUNT, Format.REMOTE -> data.writeString(requireNotNull(bondedDevice).second)
                        Format.CONNECTED -> {
                            data.writeInt(1)
                            data.writeString(requireNotNull(bondedDevice).second)
                            data.writeString(null)
                            data.writeInt(-1)
                            data.writeInt(-1)
                            data.writeInt(BluetoothDevice.BOND_BONDED)
                            data.writeLong(0L)
                            data.writeString(null)
                            data.writeInt(requireNotNull(arg))
                        }
                        Format.FOLDERS -> { data.writeInt(0); data.writeInt(100) }
                        Format.TABLE,Format.STATIONS -> {
                            data.writeInt(requireNotNull(arg)/100)
                            data.writeInt(arg%100)
                            if(q.format==Format.STATIONS) data.writeInt(-1)
                        }
                        Format.BT_COUNT -> {
                            data.writeInt(BluetoothListCounts.SOURCE)
                            data.writeInt(requireNotNull(arg))
                            if (q.code == BluetoothListCounts.FILTERED_COUNT_QUERY) data.writeInt(-1)
                        }
                        Format.COLOR -> {
                            data.writeInt(requireNotNull(arg)/1000)
                            data.writeInt((arg/100)%10)
                            data.writeInt(1)
                            data.writeInt(1)
                            data.writeInt(arg%100-5)
                        }
                        Format.AVRCP -> {
                            data.writeInt(0)
                            data.writeInt(requireNotNull(arg))
                        }
                        Format.LAST_INTENT -> {
                            val pkg="com.mitsubishielectric.ada.app."
                            val target=when (arg) {
                                1 -> "carplay/.MainActivity.CarPlayMainActivity"
                                2 -> "androidauto/.ui.MainActivity"
                                3 -> "mirrorlink/.activity.OpeningDivideActivity"
                                4 -> "appmode/.AppModeMainActivity"
                                else -> error("Unlisted component")
                            }
                            data.writeString("#Intent;component=$pkg$target;end")
                        }
                        Format.CAM_DATA -> cameraRequest(data,q.code,arg)
                        Format.DICT -> {
                            data.writeInt(requireNotNull(arg))
                            data.writeInt(-1)
                        }
                        Format.NAV_SETTING -> {
                            data.writeInt(1)
                            data.writeInt(0)
                            data.writeValue(null)
                        }
                        Format.SETTING -> {
                            data.writeInt(1)
                            data.writeInt(requireNotNull(arg))
                            data.writeValue(null)
                            data.writeList(null)
                            data.writeIntArray(null)
                        }
                        Format.RADIO_OPTION -> {
                            data.writeInt(requireNotNull(arg)/100)
                            data.writeInt(arg%100)
                        }
                        Format.CLOCK -> data.writeInt(2)
                        else -> if (arg!=null) data.writeInt(arg)
                    }
                    if (trace != null) {
                        started = SystemClock.elapsedRealtimeNanos()
                        val parameters = if (arg != null && policy == null && bondedDevice == null && arg in q.args)
                            mapOf("arg_selector" to arg.toLong()) else emptyMap()
                        trace.reportDetails(traceId, ReadTracePhase.START, started, details = parameters, request = request)
                    }
                }) { reply ->
                    if (!reading()) emptyList()
                    else if (withLocation && !canReadLocation()) {
                        val state = locationBlockedState()
                        listOf(payload.failure(state, if (state == DataState.DENIED) "位置授权已失效，丢弃在途回复"
                            else "定位授权未确认，丢弃在途回复"))
                    }
                    else payload.query(reply,q,arg)
                }
            } catch (caught: SecurityException) {
                ReadTrace.failure(caught)
                listOf(payload.failure(DataState.DENIED,"服务拒绝读取"))
            }
              catch (e: RuntimeException) {
                  ReadTrace.failure(e)
                  listOf(payload.failure(DataState.INVALID,e.javaClass.simpleName))
              } catch (e: RemoteException) {
                  ReadTrace.failure(e)
                if (trace != null && started != 0L) ReadTraceBus.finish(trace, traceId, started, null, request = request)
                throw e
            }
            if (trace != null && started != 0L) {
                val response = queryTraceResponse(rows, traceId + (arg?.let { ".$it" } ?: ""), q)
                ReadTraceBus.finish(trace, traceId, started, rows, request = request, response = response)
            }
            return rows
        }


        fun cameraIdle(): Boolean = call(165, {}) { it.number() == 7 && it.dataAvail() == 0 } &&
            call(182, {}) { !it.bool() && it.dataAvail() == 0 }

        fun setRearView(view: My16Ada.RearView): Boolean = call(15, {
            it.writeInt(1)
            it.writeInt(My16Ada.Camera.REAR_WIDE.id)
            it.writeInt(1)
            it.writeInt(view.mode)
        }) { it.number() == 0 && it.dataAvail() == 0 }

        fun cameraPower(id: Int, on: Boolean): Boolean {
            require(id == 0 || id == 1)
            if (on && !alive()) return false
            return call(if (on) 57 else 58, { it.writeInt(id) }) { it.bool() && it.dataAvail() == 0 }
        }


        @Volatile private var drivingEvent: Reading? = null

        fun canPreview(turn: Boolean, monitoring: Boolean = false): Boolean {
            if (!alive() || !cameraIdle()) return false
            val event = drivingEvent
            val driving = if (monitoring && event != null) {
                event.value?.toIntOrNull()
            } else {

                val value = call(79, {}) {
                    val status = it.number()
                    require(it.dataAvail() == 0)
                    status
                }
                if (event != null && event.value != value.toString() && drivingEvent === event) drivingEvent = null
                value
            }
            return driving == 0 || (turn && driving == 1)
        }

        fun cameraConnected(id: Int): Boolean? {
            if (!alive() || binder.interfaceDescriptor != ep.descriptor) return null
            return call(13, { cameraRequest(it, 13, id) }) { reply ->
                val fields = cameraReply(reply, 13)
                if (fields["status"] != 0 || reply.dataAvail() != 0) null
                else when (fields["cameraState"]) {
                    0 -> true
                    1 -> false
                    else -> null
                }
            }
        }

        private fun <T> call(code: Int? = null, encode: (Parcel)->Unit, query: Query? = null, decode: (Parcel)->T): T {
            if (!FirmwareCompatibility.vendorSupported) throw SecurityException("Unsupported build")
            val data=Parcel.obtain()
            val reply=Parcel.obtain()
            try {
                data.writeInterfaceToken(ep.descriptor)
                encode(data)
                if (query != null) query.transact(binder, data, reply)
                else binder.transactLogged(ep.descriptor, requireNotNull(code), data, reply)
                reply.need(4)
                reply.readException()
                return decode(reply)
            } finally { reply.recycle(); data.recycle() }
        }

        @IgnorableReturnValue
        private fun register(w: Watch,cb: IBinder,add: Boolean): Boolean {
            return call(if (add) w.add else w.remove,{
                it.writeStrongBinder(cb)
                if (ep.id=="strg" && w.add==16) it.writeInt(0)
            }) { reply ->
                val accepted=when(w.ack) {
                    Ack.TRUE -> reply.bool()
                    Ack.ZERO -> reply.number()==0
                    Ack.VOID -> true
                }
                require(reply.dataAvail()==0)
                accepted
            }
        }
        private fun subscribe(w: Watch) {
            val cb=Callback(this,w)
            val sensitive=w.needsLocation()
            val key=prefix+"."+w.add
            val name=w.callback.substringAfterLast('.')
            val ok=try { register(w,cb,true) } catch (e: Exception) {
                ReadTrace.failure(e)

                detach(w,cb)
                batch(listOf(result(key,name,if (e is SecurityException) DataState.DENIED else DataState.ERROR,e.javaClass.simpleName)))
                return
            }
            if (ok) {
                val keep=synchronized(registrations) {
                    if (reading() && (!sensitive || location?.get() == true)) { registrations[w]=cb; true } else false
                }
                if (keep) cb.registeredAt = SystemClock.elapsedRealtime() else { detach(w,cb); return }
            } else cb.retire()
            batch(listOf(result(key,name,if (ok) DataState.WAITING else DataState.UNAVAILABLE,
                if (!ok) "服务未接受监听" else if (w.ack==Ack.VOID) "已发送监听请求，接口无返回码" else "已登记，等待事件")),
                includesLocation=sensitive)
        }
        private fun detach(w: Watch,cb: Callback) {
            cb.retire()
            try { register(w,cb,false) } catch (caught: Exception) { ReadTrace.failure(caught) }
        }
        fun measure(trace: ReadTrace?) {
            if (!alive() || !measuring.compareAndSet(false,true)) {
                trace?.report("hu.unit.8", ReadTracePhase.NOT_SENT, 0L, DataState.UNAVAILABLE)
                return
            }
            val w=ep.watches.single { it.add==8 }
            val cb=Callback(this,w)
            once=cb
            batch(listOf(result("hu.unit.8","主板温度",DataState.WAITING,"单次测量请求已排队")))
            try {
                pool.execute {
                    if (!alive() || once!==cb) {
                        trace?.report("hu.unit.8", ReadTracePhase.NOT_SENT, 0L, DataState.UNAVAILABLE)
                        return@execute
                    }
                    try {
                        require(binder.interfaceDescriptor==ep.descriptor)
                        val accepted = ReadTraceBus.withTrace(trace) {
                            ReadTraceBus.value("hu.unit.8",
                                { if (it) DataState.WAITING else DataState.UNAVAILABLE },
                                { if (it is SecurityException) DataState.DENIED else DataState.ERROR },
                                request = "callback=<local>", response = { "accepted=$it" }) {
                                cb.measurementSentAt = SystemClock.elapsedRealtimeNanos()
                                register(w,cb,true)
                            }
                        }
                        if (!accepted) {
                            finishMeasurement(w,cb,DataState.UNAVAILABLE,"服务未接受测量请求")
                            return@execute
                        }
                        val keep=synchronized(registrations) {
                            if (alive() && once===cb) { registrations[w]=cb; true } else false
                        }
                        if (!keep) detach(w,cb)
                        else coordinator.schedule({
                            finishMeasurement(w,cb,DataState.UNAVAILABLE,"3 秒内未收到温度",
                                phase = ReadTracePhase.NO_RECEIPT)
                        },3,TimeUnit.SECONDS)
                    } catch (e: Exception) {
                        val state = if (e is SecurityException) DataState.DENIED else DataState.ERROR
                        if (cb.measurementSentAt == 0L) trace?.report("hu.unit.8", ReadTracePhase.NOT_SENT, 0L, state)
                        ReadTrace.failure(e)
                        detach(w,cb)
                        finishMeasurement(w,cb,state,e.javaClass.simpleName)
                    }
                }
                coordinator.schedule({
                    finishMeasurement(w,cb,DataState.ERROR,"请求超时，无法中断系统同步调用",
                        phase = if (cb.measurementSentAt == 0L) ReadTracePhase.NOT_SENT else ReadTracePhase.TIMEOUT)
                },8,TimeUnit.SECONDS)
            } catch (caught: RejectedExecutionException) {
                ReadTrace.failure(caught)
                trace?.report("hu.unit.8", ReadTracePhase.NOT_SENT, 0L, DataState.UNAVAILABLE)
                finishMeasurement(w,cb,DataState.UNAVAILABLE,"读取队列已满", phase = ReadTracePhase.NOT_SENT)
            }
        }

        private fun finishMeasurement(w: Watch,cb: Callback,state: DataState,note: String,raw: Int?=null,
                                      phase: ReadTracePhase = ReadTracePhase.OBSERVED) {
            val registered=synchronized(registrations) {
                if (once!==cb) return
                once=null
                cb.retire()
                registrations.remove(w)!=null
            }
            ReadTrace.listener?.reportDetails("hu.unit.8.observation", phase,
                if (phase == ReadTracePhase.OBSERVED) 0L else cb.measurementSentAt, state,
                response = raw?.let { "raw=$it;unit=unconfirmed;association=listener_only" })
            val row=Reading("hu.unit.8.event.1","主板温度原值",ep.group,raw?.toString(),state=state,
                source=w.callback+" #1",detail=note,valueType="Int")
            batch(listOf(row,result("hu.unit.8","主板温度测量",state,note,if (state==DataState.OK) "已收到" else null)))
            if (registered) {
                try { cleanup.execute { detach(w,cb) } } catch (caught: RejectedExecutionException) { ReadTrace.failure(caught) }
            }
            measuring.set(false)
        }
        private fun unregister(snapshot: Map<Watch,Callback>) {
            if (snapshot.isEmpty()) return
            snapshot.values.forEach { it.retire() }
            val task=Runnable { snapshot.forEach { [watch,cb] -> detach(watch,cb) } }
            try { cleanup.execute(task) } catch (caught: RejectedExecutionException) {
                ReadTrace.failure(caught)
                try { pool.execute(task) } catch (caught: RejectedExecutionException) { ReadTrace.failure(caught) }
            }
        }

        fun removeLocationWatches() {
            val snapshot=synchronized(registrations) {
                val removed=registrations.filterKeys { it.needsLocation() }
                removed.keys.forEach { registrations.remove(it) }
                removed
            }
            unregister(snapshot)
        }

        fun close() {
            closed=true
            val snapshot=synchronized(registrations) {
                once?.let {
                    ReadTraceBus.report("hu.unit.8.observation", ReadTracePhase.CANCELLED, it.measurementSentAt)
                    it.retire()
                }
                once=null
                registrations.toMap().also { registrations.clear() }
            }
            unregister(snapshot)
        }

        fun receive(cb: Callback, code: Int, data: Parcel, reply: Parcel?, flags: Int, arrival: Long): Boolean {
            if (!alive() || !cb.attached()) return false
            val watch=cb.watch
            val registration=cb.registeredAt
            val audio=when {
                isUnit && watch.add == 2 -> audioEvents
                !isUnit && (watch.add == 1 || watch.add == 131) -> audioEvents
                else -> null
            }
            val event=watch.events.firstOrNull { it.code==code }
            if (event==null && code !in watch.ignored) return false

            val diagnostic = if (event?.layout == "TCU_DIAG") synchronized(this) {
                readTokens to cb.diagnostics(readTokens[TCU_DIAGNOSTICS])
            } else null
            val key=prefix+"."+watch.add
            val drivingChange = isCamera && watch.add == 76 && code == 1
            val mainPower = ep.id == "av" && watch.add == 1 && code == 1 && event != null
            val soundChange = ep.id == "av" && (watch.add == 1 || watch.add == 3) && code == 5 && event != null
            val unitChange = isUnit && (watch.add == 2 || watch.add == 5) && code == 1 && event != null
            val dictionaryChange = ep.id == "avspeech" && watch.add == 16 && code == 1 && event != null
            try {
                data.enforceInterface(watch.callback)
                if (event!=null) {



                    if (ep.id == "av" && ((watch.add == 131 && code == 1) || (watch.add == 1 && code == 2)) &&
                        cb.attached()) retireMediaReports(devicesChanged = watch.add == 131)



                    if (ep.id == "av" && (watch.add == 1 || watch.add == 3) && code == 1 && cb.attached())
                        invalidateReadings(listOf("hu.av.13"), "音响开关标志变化，等待重新读取")


                    if (ep.id == "av" && watch.add == 1 && code == 10 && cb.attached())
                        invalidateReadings(listOf("hu.av.96", "hu.av.66"), "光盘状态变化，等待重新读取")
                    require(event.oneway == ((flags and IBinder.FLAG_ONEWAY)!=0))
                    val strict = watch.needsLocation()
                    val withLocation = (strict || event.includesLocation()) && canReadLocation()
                    if (strict && !withLocation) {

                        if (!event.oneway) reply?.writeNoException()
                        return true
                    }
                    if (isUnit && watch.add==8) {
                        val raw=data.number()
                        require(data.dataAvail()==0)
                        val valid=raw in -40..125
                        finishMeasurement(watch,cb,if (valid) DataState.OK else DataState.INVALID,
                            if (valid) "sensor=5，服务已减 40，物理单位未确认" else "无效温度码 $raw",
                            if (valid) raw else null)
                        if (!event.oneway) reply?.writeNoException()
                        return true
                    }
                    val payload=VendorPayload("$key.event.$code",event.label,ep.group,watch.callback+" #"+code+" "+event.method,
                        cached=event.cached,showLocationDetails=withLocation,showMediaText=showMediaText)
                    val rows=payload.event(data,event,diagnostic?.second)
                    if (!alive() || !cb.attached() || (withLocation && location?.get() != true)) {
                        if (!event.oneway) reply?.writeNoException()
                        return true
                    }

                    if (event.layout == "TCU" && rows.firstOrNull()?.value != "1")
                        invalidateReadings(listOf(TCU_DIAGNOSTICS), "TCU 连接未确认，已丢弃诊断分片")
                    if (ep.id == "av" && watch.add == 1 && (code == 1 || code == 2))
                        invalidatePlaybackReadings(code, rows)
                    if (ep.id == "av" && (watch.add == 1 || watch.add == 3)) {
                        if (code == 6 && event.method == "onDisplayModeStatusEvent") {
                            val mode = rows.singleOrNull()
                            if (mode != null && mode.id == "hu.av.${watch.add}.event.6.0" &&
                                mode.state == DataState.OK && (mode.value?.toIntOrNull() ?: -1) in 0..4)
                                invalidateReadings(displayScopes, "显示模式变化，等待重新读取")
                        }
                        if (code == 15) invalidateBrowsing(watch.add, rows)
                        if (code == 16) invalidateLists(watch.add, rows)
                    }
                    if (soundChange) invalidateSound(watch.add, rows)
                    if (unitChange) invalidateUnit(watch.add, rows)
                    if (dictionaryChange) invalidateDictionary(rows.takeIf { data.dataAvail() == 0 })
                    if (mainPower) {
                        val power = rows.singleOrNull()
                        if (data.dataAvail() != 0 || power == null || power.id != "hu.av.1.event.1.0" ||
                            power.state != DataState.OK || power.value != "true") retireMediaReports()
                    }
                    if (data.dataAvail() == 0 && rows.isNotEmpty()) {
                        val layout = event.layout
                        val carriesData = layout.isNotEmpty() && layout != "SKIP_TEXT" && layout != "VOICE_EVENT"
                        Reading.CallbackReceipt(registration, arrival, carriesData, event.cached).attachTo(rows)
                        traceReadObservation("$key.event.$code", carriesData, rows)
                    }
                    if (drivingChange) {
                        drivingEvent = rows.singleOrNull()?.takeIf {
                            it.id == "hu.camera.76.event.1.0" && it.hasCallbackProof() &&
                                it.state == DataState.OK && (it.value == "0" || it.value == "1")
                        }
                    }

                    if (soundChange && watch.add == 3)
                        audioEvents?.onSoundChange(3, rows.takeUnless { values ->
                            values.any { it.state == DataState.INVALID || it.state == DataState.UNSUPPORTED }
                        })
                    if (audio != null) {
                        if (rows.any { it.state == DataState.INVALID || it.state == DataState.UNSUPPORTED })
                            audio.invalidate()
                        else if (!isUnit) audio.accept(watch.add, code, rows)
                        else if (code == 1) audio.acceptAuxiliary(rows)
                    }
                    val possibleReplay = ep.id == "aaevents" && watch.add == 4 && code == 1 &&
                        !cb.navigationSeen.getAndSet(true)
                    val note = if (possibleReplay) "已收到事件（可能为注册初值）" else "已收到事件"
                    batch(rows + result(key, watch.callback.substringAfterLast('.'), DataState.OK, note, event.method),
                        includesLocation=withLocation, callback=cb, tokens=diagnostic?.first)
                }


                if ((flags and IBinder.FLAG_ONEWAY)==0) reply?.writeNoException()
                return true
            } catch (caught: SecurityException) {
                ReadTrace.failure(caught)
                return false
            }
              catch (e: RuntimeException) {
                  ReadTrace.failure(e)
                if (drivingChange) drivingEvent = null
                if (soundChange && alive() && cb.attached()) {
                    invalidateSound(watch.add, null)
                    if (watch.add == 3) audioEvents?.onSoundChange(3, null)
                }
                if (unitChange && cb.attached()) invalidateUnit(watch.add, null)
                if (dictionaryChange && cb.attached()) invalidateDictionary(null)
                if (mainPower && cb.attached()) retireMediaReports()
                if (event?.layout == "TCU") invalidateReadings(listOf(TCU_DIAGNOSTICS), "TCU 连接回报无效，已丢弃诊断分片")
                diagnostic?.second?.reset()
                audio?.invalidate()
                batch(listOf(result("$key.event.$code",watch.callback.substringAfterLast('.'),DataState.INVALID,e.javaClass.simpleName)),
                    callback=cb, tokens=diagnostic?.first)
                return false
            }
        }
    }
}
