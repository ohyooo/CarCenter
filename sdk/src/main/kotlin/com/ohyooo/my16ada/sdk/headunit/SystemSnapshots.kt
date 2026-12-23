
package com.ohyooo.my16ada.sdk.headunit

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.ReadTrace
import com.ohyooo.my16ada.sdk.ReadTraceBus
import com.ohyooo.my16ada.sdk.ReadTracePhase
import com.ohyooo.my16ada.sdk.reportDetails
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import com.ohyooo.my16ada.sdk.FirmwareCompatibility
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.ReadingMatcher
import com.ohyooo.my16ada.sdk.Subscription
import com.ohyooo.my16ada.sdk.withRequestStart
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private typealias SnapshotRows = Map<AndroidSection, MutableMap<String, Reading>>


internal class SystemSnapshots(
    private val app: Context,
    private val location: AtomicBoolean?,
    private val locationDenied: AtomicBoolean,
    private val revealIdentifiers: Boolean,
    private val current: () -> Boolean,
    private val invalidateBonds: () -> Unit,
    private val invalidatePlayback: () -> Unit,
    private val enableAudio: Boolean,
    private val publish: (List<Reading>) -> Unit
) {
    private data class Signal(private val ids: List<String>) {
        constructor(vararg ids: String) : this(ids.asList())
        val matcher = ReadingMatcher(ids)
        val sections = ids.mapTo(linkedSetOf()) { requireNotNull(AndroidSection.forPrefix(it)) }.apply {
            if ("hu.bt" in ids) add(AndroidSection.BLUETOOTH_PROFILES)
        }
    }

    private companion object {
        const val LIMIT_MS = 10_000L
        const val SNAPSHOT_ID = "hu.snapshot.state"
        const val MAX_QUEUED_AUDIT = 8
        fun ReadTrace?.reportSnapshot(phase: ReadTracePhase, started: Long = 0L, state: DataState? = null,
            sections: Set<AndroidSection>? = null, unlinked: Boolean = false,
            batch: Long = 0L, sharedWorker: Boolean = false, requestCreatedNanos: Long? = null) {
            val scope = sections?.let {
                if (it.isEmpty()) "sections=all" else it.joinToString(",", "sections=") { section -> section.key }
            }
            this?.reportDetails(SNAPSHOT_ID, phase, started, state,
                details = requestCreatedNanos?.let { mapOf("request_created_nanos" to it) }.orEmpty(),
                request = scope,
                response = if (unlinked) "audit=not_linked" else null,
                androidBatchStartedNanos = batch, sharedAndroidWorker = sharedWorker)
        }


        val MEDIA_OUTPUT = arrayOf("hu.audio.volume.3", "hu.audio.max.3", "hu.audio.musicRate", "hu.audio.pcmBuffer")
        const val SCO_LEVEL = "hu.audio.volume.6"
        const val SCO_LIMIT = "hu.audio.max.6"
        val BT = Signal("hu.bt", "hu.audio.a2dp", "hu.audio.sco", SCO_LEVEL, SCO_LIMIT, *MEDIA_OUTPUT)
        val BONDS = Signal("hu.bt.paired", "hu.bt.device")
        const val CONNECTION_ID = "hu.bt.connectionNotice"
        val DISCOVERY = Signal("hu.bt.discovery")
        val SCAN_MODE = Signal("hu.bt.scan")
        const val A2DP_ID = "hu.bt.profile.${BluetoothProfile.A2DP}"
        const val PLAYING_ID = "hu.bt.profile.playing"
        val PLAYING = Signal(PLAYING_ID)
        val CONNECTION = Signal(CONNECTION_ID, A2DP_ID, PLAYING_ID)
        val A2DP = Signal(A2DP_ID, PLAYING_ID, "hu.audio.a2dp", *MEDIA_OUTPUT)
        const val HEADSET_ID = "hu.bt.profile.${BluetoothProfile.HEADSET}"
        const val HEADSET_AUDIO_ID = "hu.bt.profile.headsetAudio"
        val HFP = Signal(HEADSET_ID, HEADSET_AUDIO_ID, "hu.audio.sco", SCO_LEVEL, SCO_LIMIT)
        val SCO = Signal(HEADSET_AUDIO_ID, "hu.audio.sco", SCO_LEVEL, SCO_LIMIT)

        const val STORAGE_FULL = "android.intent.action.DEVICE_STORAGE_FULL"
        const val STORAGE_NOT_FULL = "android.intent.action.DEVICE_STORAGE_NOT_FULL"
        val LOW_NOTICE = Signal("hu.storage.low")
        val FULL_NOTICE = Signal("hu.storage.full")
        const val SCREEN_ID = "hu.power.screen"
        val SCREEN = Signal(SCREEN_ID)
        val CONFIG = Signal("hu.screen", "hu.ui", "hu.displays")
        val WIRED = Signal("hu.audio.wired", "hu.audio.wiredMic", *MEDIA_OUTPUT)

        const val HDMI = "android.intent.action.HDMI_AUDIO_PLUG"
        const val ANALOG = "android.intent.action.ANALOG_AUDIO_DOCK_PLUG"
        const val DIGITAL = "android.intent.action.DIGITAL_AUDIO_DOCK_PLUG"
        val HDMI_STATE = Signal("hu.audio.hdmiPlug")
        val ANALOG_STATE = Signal("hu.audio.analogDock")
        val DIGITAL_STATE = Signal("hu.audio.digitalDock")
        val MEDIA = Signal(*MEDIA_OUTPUT)
        const val USB_STATE = "android.hardware.usb.action.USB_STATE"
        const val USB_AUDIO = "android.intent.action.USB_AUDIO_ACCESSORY_PLUG"
        val USB_LINK = Signal("hu.usb.mode.connected", "hu.usb.mode.configured")
        val USB_SOURCE = Signal("hu.usb.mode.audioSource")
        val ACCESSORIES = Signal("hu.usb.accessory", "hu.usb.access.accessory")
        val DOCK = Signal("hu.ui.dock")
        val USB = Signal("hu.usb")
        val WIFI = Signal("hu.wifi")
        val WIFI_SIGNAL = Signal("hu.wifi.rssi", "hu.wifi.speed")
        val NETWORK = Signal("hu.network", "hu.networks")
        val DISPLAYS = Signal("hu.displays")
        val INPUTS = Signal("hu.input", "hu.mediaKeys")
        val workers = ThreadPoolExecutor(0, 2, 10, TimeUnit.SECONDS, SynchronousQueue(),
            { task -> Thread(task,"MY16ADA-AndroidSnapshot").apply { isDaemon = true } })
    }



    private class Check(private val deadline: Long, val sections: Set<AndroidSection>, trace: ReadTrace?) : Subscription {
        private val sink = AtomicReference(trace)
        @Volatile private var cancelled = false
        override fun cancel() {
            cancelled = true
            val phase = if (SystemClock.elapsedRealtime() >= deadline) ReadTracePhase.NOT_SENT else ReadTracePhase.CANCELLED
            takeTrace().reportSnapshot(phase)
        }
        fun pending(now: Long) = !cancelled && now < deadline
        fun takeTrace(): ReadTrace? = sink.getAndSet(null)
    }


    private class Request(
        private val app: Context,
        private val location: AtomicBoolean?,
        private val locationDenied: AtomicBoolean,
        private val revealIdentifiers: Boolean,
        val sections: Set<AndroidSection>,
        val automatic: Boolean,
        private val collectProcessMemory: Boolean,
        private val plugs: PlugState,
        private val usbModeOnly: Boolean,
        val bluetoothStatusOnly: Boolean,
        private val audioNoticeOnly: Boolean,
        private val wifiSignalFor: Int?,
        private val enableAudio: Boolean,
        trace: ReadTrace?,
        shared: List<ReadTrace>,
        private val merged: Boolean,
        private val hasPrimaryAudit: Boolean,
        @Volatile var deliver: ((Request, SnapshotRows?, Exception?) -> Unit)?
    ) : Runnable {
        @Volatile var progress: ((AndroidSection, Collection<Reading>) -> Unit)? = null
        val publishedSections = mutableSetOf<AndroidSection>()


        val invalidated = HashSet<Signal>()

        val checks = CopyOnWriteArrayList<Check>()
        val sharedTraces = CopyOnWriteArrayList(shared)
        private val traceSink = AtomicReference(trace)
        @Volatile private var workerStartedNanos = 0L

        private val forwardTrace = if (trace == null) null else ReadTrace { event ->
            if (valid()) {
                event.androidBatchStartedNanos = workerStartedNanos
                event.sharedAndroidWorker = merged
                traceSink.get()?.accept(event)
            }
        }

        fun finishTrace(phase: ReadTracePhase, state: DataState? = null) {
            val batch = workerStartedNanos
            val actual = if (phase == ReadTracePhase.TIMEOUT && batch == 0L) ReadTracePhase.NOT_SENT else phase
            val primary = traceSink.getAndSet(null)
            if (!merged || batch != 0L || !hasPrimaryAudit)
                primary.reportSnapshot(actual, batch, state, sections = sections, batch = batch,
                    sharedWorker = merged && batch != 0L)


            val sharedPhase = if (actual == ReadTracePhase.FINISH && batch != 0L) ReadTracePhase.SHARED else actual
            if (merged && hasPrimaryAudit) primary.reportSnapshot(sharedPhase, batch, state, batch = batch)
            for (sink in sharedTraces) if (sharedTraces.remove(sink))
                sink.reportSnapshot(sharedPhase, batch, state, batch = batch)
        }

        val deniedPrefixes = HashSet<String>()
        fun obsolete(id: String) = invalidated.isNotEmpty() && invalidated.any { it.matcher.matches(id) }



        val startedNanos = SystemClock.elapsedRealtimeNanos()
        private val start = startedNanos / 1_000_000L


        fun includes(section: AndroidSection) = when {
            !enableAudio && section.isAudioSection -> false
            audioNoticeOnly && section == AndroidSection.AUDIO -> false
            usbModeOnly && section == AndroidSection.USB -> false
            wifiSignalFor != null && section == AndroidSection.WIFI -> false
            automatic && (section == AndroidSection.STORAGE || section == AndroidSection.AUDIO_POLICY) -> false
            else -> sections.isEmpty() || section in sections ||
                (enableAudio && section == AndroidSection.BLUETOOTH_PROFILES && AndroidSection.BLUETOOTH in sections)
        }
        fun expired() = SystemClock.elapsedRealtime() - start >= LIMIT_MS
        private fun valid() = deliver != null && !expired()

        override fun run() {
            if (!valid()) return
            workerStartedNanos = SystemClock.elapsedRealtimeNanos()
            traceSink.get().reportSnapshot(ReadTracePhase.START, workerStartedNanos, sections = sections,
                batch = workerStartedNanos, sharedWorker = merged, requestCreatedNanos = startedNanos)
            val rows = try {
                SystemReadings(app, location, locationDenied, revealIdentifiers, sections, collectProcessMemory, plugs,
                    usbModeOnly = usbModeOnly, automatic = automatic,
                    bluetoothStatusOnly = bluetoothStatusOnly, audioNoticeOnly = audioNoticeOnly,
                    wifiSignalFor = wifiSignalFor, enableAudio = enableAudio, trace = forwardTrace,
                    progress = progress, current = ::valid).snapshot()
            }
            catch (e: Exception) {
                ReadTrace.failure(e)
                deliver?.invoke(this, null, e); return
            }


            for (block in rows.values) for (row in block.values) {
                if (row.withRequestStart(startedNanos).state == DataState.DENIED)
                    deniedPrefixes.add(if (row.id.startsWith("hu.bt.")) "hu.bt." else row.id.substringBeforeLast('.') + ".")
            }
            deliver?.invoke(this, rows, null)
        }
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var task: Request? = null


    private var queued: Set<AndroidSection>? = null
    private var queuedMerged = false
    private val queuedAudit = ArrayList<ReadTrace>(0)
    private var firstRequest = true
    private val last = linkedMapOf<AndroidSection, MutableMap<String, Reading>>()
    private val timeout = Runnable { task?.let { finish(it, null, null) } }




    @Volatile private var registered: IntentFilter? = null
    @Volatile private var displays: DisplayManager? = null
    @Volatile private var inputs: InputManager? = null
    private var displayNotice: Reading? = null
    private var inputNotice: Reading? = null
    private val changes = Changes(this)
    @Volatile private var policy: PolicyChanges? = null
    private val dirty = linkedSetOf<AndroidSection>()
    private var plugs = PlugState()
    private var usbInventoryDirty = false
    private var btInventoryDirty = false
    private var audioRouteDirty = false
    private var wifiSignalOnly = false
    private val liveAudioPlugs = HashSet<String>()
    private var screenOn: Boolean? = null
    private var signalQueued = false
    private var earliestSignal = 0L
    private val refreshChanges = Runnable {
        signalQueued = false
        if (current() && screenOn == true && dirty.isNotEmpty() && task == null) {
            if (!enableAudio) dirty.removeAll { it.isAudioSection }
            if (dirty.isEmpty()) return@Runnable
            if (wifiSignalOnly && wifiNetwork() == null) {
                wifiSignalOnly = false
                dirty.remove(AndroidSection.WIFI)
                if (dirty.isEmpty()) return@Runnable
            }
            earliestSignal = SystemClock.uptimeMillis() + 1_000L
            begin(dirty.toSet(), automatic = true)
        }
    }

    private fun scheduleChanges() {
        if (!current() || screenOn != true || signalQueued || task != null || dirty.isEmpty()) return
        val whenReady = maxOf(earliestSignal, SystemClock.uptimeMillis() + 350L)
        signalQueued = main.postAtTime(refreshChanges, whenReady)
    }



    private class Changes(@Volatile var owner: SystemSnapshots?) : BroadcastReceiver(),
        DisplayManager.DisplayListener, InputManager.InputDeviceListener {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action ?: return
            when (action) {
                HDMI, ANALOG, DIGITAL, USB_AUDIO -> owner?.audioPlug(action, intent, isInitialStickyBroadcast)
                USB_STATE -> owner?.usbState(intent)

                @Suppress("DEPRECATION") Intent.ACTION_DEVICE_STORAGE_LOW, STORAGE_FULL -> owner?.broadcast(action, intent)
                Intent.ACTION_HEADSET_PLUG -> owner?.headset(intent, isInitialStickyBroadcast)
                Intent.ACTION_DOCK_EVENT -> owner?.dock(intent, isInitialStickyBroadcast)
                else -> if (!isInitialStickyBroadcast) owner?.broadcast(action, intent)
            }
        }
        override fun onDisplayAdded(displayId: Int) { owner?.displayChanged(displayId, "添加", inventory=true) }
        override fun onDisplayChanged(displayId: Int) { owner?.displayChanged(displayId, "变更") }
        override fun onDisplayRemoved(displayId: Int) { owner?.displayChanged(displayId, "移除", inventory=true) }
        override fun onInputDeviceAdded(deviceId: Int) { owner?.inputChanged("添加") }
        override fun onInputDeviceChanged(deviceId: Int) { owner?.inputChanged("变更") }
        override fun onInputDeviceRemoved(deviceId: Int) { owner?.inputChanged("移除") }
    }



    private class PolicyChanges(main: Handler, private val changes: Changes) : ContentObserver(main) {
        val signals = mapOf(
            Settings.System.getUriFor(Settings.System.SOUND_EFFECTS_ENABLED) to Signal("hu.audioPolicy.soundEffects"),
            Settings.System.getUriFor(Settings.System.MODE_RINGER_STREAMS_AFFECTED) to Signal("hu.audioPolicy.ringerStreams"),
            Settings.System.getUriFor(Settings.System.MUTE_STREAMS_AFFECTED) to Signal("hu.audioPolicy.muteStreams"),
            Settings.System.getUriFor(STORED_MUSIC_LEVEL) to Signal("hu.audioPolicy.storedMusic"),
            Settings.System.getUriFor(STORED_SCO_LEVEL) to Signal("hu.audioPolicy.storedSco")
        )

        override fun onChange(selfChange: Boolean, uri: Uri?) {
            val owner = changes.owner ?: return
            if (owner.policy !== this || !owner.current() || uri == null) return
            val signal = signals[uri] ?: return
            owner.discard(signal)
            owner.dirty.add(AndroidSection.AUDIO_POLICY)
            owner.scheduleChanges()
        }
    }

    private fun discard(signal: Signal) {
        val channels = signal.matcher


        if (task?.invalidated?.add(signal) == false) return
        val removed = ArrayList<Reading>()
        for (section in signal.sections) {
            val previous = last[section]?.values?.iterator() ?: continue
            while (previous.hasNext()) {
                val row = previous.next()
                if (row.state == DataState.DENIED || !channels.matches(row.id)) continue
                previous.remove()
                if (row.value != null || row.state != DataState.UNAVAILABLE)
                    removed.add(row.copy(value=null, state=DataState.UNAVAILABLE,
                        sampledAtMillis=null, valueType=null, detail="设备、连接或设置已变化，等待重新读取"))
            }
        }
        if (removed.isNotEmpty()) publish(removed)
    }



    private fun appendNotices(rows: MutableList<Reading>) {
        if (screenOn != true) return
        displayNotice?.let { if (displays != null) rows.add(it) }
        inputNotice?.let { if (inputs != null) rows.add(it) }
        displayNotice = null
        inputNotice = null
    }

    private fun displayChanged(id: Int, change: String, inventory: Boolean = false) {
        if (!current() || displays == null) return
        displayNotice = Reading("hu.systemEvents.display", "显示器变更通知", "系统", change,
            state=DataState.CACHED, source="DisplayManager.DisplayListener",
            detail="本轮最近一次显示器通知类别，不代表当前连接或刷新成功")
        discard(when {
            inventory -> DISPLAYS
            id == Display.DEFAULT_DISPLAY -> Signal("hu.displays.$id", "hu.screen")
            else -> Signal("hu.displays.$id")
        })
        dirty.add(AndroidSection.DISPLAY)
        if (id == Display.DEFAULT_DISPLAY) dirty.add(AndroidSection.SCREEN)
        scheduleChanges()
    }

    private fun inputChanged(change: String) {
        if (!current() || inputs == null) return
        inputNotice = Reading("hu.systemEvents.input", "输入设备变更通知", "系统", change,
            state=DataState.CACHED, source="InputManager.InputDeviceListener",
            detail="本轮最近一次设备清单变化类别，不是按键或触摸事件")

        discard(INPUTS)
        dirty.add(AndroidSection.INPUT)
        dirty.add(AndroidSection.MEDIA_KEYS)
        scheduleChanges()
    }

    private fun acceptPlug(action: String, initial: Boolean): Boolean {
        if (!current() || registered?.hasAction(action) != true) return false


        if (initial) return action !in liveAudioPlugs
        liveAudioPlugs.add(action)
        return true
    }

    private fun dock(intent: Intent, initial: Boolean) {
        if (!acceptPlug(Intent.ACTION_DOCK_EVENT, initial)) return
        val state = try { PlugState.dockState(intent) } catch (caught: RuntimeException) {
            ReadTrace.failure(caught)
            null
        }
        val previous = plugs
        plugs = previous.copy(dockSeen = true, dock = state)
        if (initial || previous == plugs) return
        discard(DOCK)
        dirty.add(AndroidSection.UI)


        fun routed(code: Int?) = code == 1 || code == 2 || code == 4
        if (routed(state) || (state == 0 && routed(previous.dock))) {
            discard(MEDIA)
            markAudioRoute()
        }
        scheduleChanges()
    }

    private fun headset(intent: Intent, initial: Boolean) {
        if (!acceptPlug(Intent.ACTION_HEADSET_PLUG, initial)) return
        val microphone = try { PlugState.microphone(intent) } catch (caught: RuntimeException) {
            ReadTrace.failure(caught)
            null
        }


        plugs = plugs.copy(headsetSeen = true, wiredMic = microphone)
        if (!initial) broadcast(Intent.ACTION_HEADSET_PLUG, intent)
    }

    private fun usbState(intent: Intent) {
        if (!current() || registered?.hasAction(USB_STATE) != true) return


        val next = try {
            val extras = intent.extras

            @Suppress("DEPRECATION")
            val connected = extras?.get("connected") as? Boolean
            @Suppress("DEPRECATION")
            val configured = extras?.get("configured") as? Boolean
            if (connected != null && configured != null && (connected || !configured))
                plugs.copy(usbConnected = connected, usbConfigured = configured)
            else plugs.copy(usbConnected = null, usbConfigured = null)
        } catch (caught: RuntimeException) {
            ReadTrace.failure(caught)
            plugs.copy(usbConnected = null, usbConfigured = null)
        }
        if (next == plugs) return
        plugs = next
        discard(USB_LINK)


        if (next.usbConfigured != true) discard(ACCESSORIES)
        dirty.add(AndroidSection.USB)
        scheduleChanges()
    }

    private fun audioPlug(action: String, intent: Intent, initial: Boolean) {
        if (!acceptPlug(action, initial)) return


        val state = try {
            when (intent.getIntExtra("state", -1)) { 0 -> false; 1 -> true; else -> null }
        } catch (caught: RuntimeException) {
            ReadTrace.failure(caught)
            null
        }
        val previous = plugs
        val changed = when (action) {
            HDMI -> { plugs = previous.copy(hdmi = state); HDMI_STATE }
            ANALOG -> { plugs = previous.copy(analog = state); ANALOG_STATE }
            DIGITAL -> { plugs = previous.copy(digital = state); DIGITAL_STATE }
            USB_AUDIO -> { plugs = previous.copy(usbAudioSource = state); USB_SOURCE }
            else -> return
        }
        if (previous == plugs) return
        discard(changed)
        if (!initial) discard(MEDIA)


        if (action == USB_AUDIO) dirty.add(AndroidSection.USB)
        if (!initial) markAudioRoute()
        else if (action != USB_AUDIO) dirty.add(AndroidSection.AUDIO)
        scheduleChanges()
    }

    private fun markAudioRoute() {
        if (!enableAudio) return
        audioRouteDirty = true
        dirty.add(AndroidSection.AUDIO)
    }



    private fun profileState(intent: Intent, headset: Boolean): Int? = try {
        val old = intent.getIntExtra(BluetoothProfile.EXTRA_PREVIOUS_STATE, -1)
        val now = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
        val range = if (headset) BluetoothHeadset.STATE_AUDIO_DISCONNECTED..BluetoothHeadset.STATE_AUDIO_CONNECTED
            else BluetoothA2dp.STATE_PLAYING..BluetoothA2dp.STATE_NOT_PLAYING
        now.takeIf { old in range && it in range && (headset || old != it) }
    } catch (caught: RuntimeException) {
        ReadTrace.failure(caught)
        null
    }



    private fun wifiNetwork() = last[AndroidSection.WIFI]?.get("hu.wifi.network")
        ?.takeIf { it.state == DataState.OK }?.value?.toIntOrNull()?.takeIf { it >= 0 }

    private fun wifiSignalChanged() {
        if (wifiNetwork() == null && task?.includes(AndroidSection.WIFI) != true) return
        discard(WIFI_SIGNAL)
        if (dirty.add(AndroidSection.WIFI)) wifiSignalOnly = true
    }

    private fun broadcast(action: String, intent: Intent) {
        if (!current() || registered?.hasAction(action) != true) return
        when (action) {
            Intent.ACTION_SCREEN_OFF -> {
                screenOn = false
                if (registered?.hasAction(WifiManager.RSSI_CHANGED_ACTION) == true) wifiSignalChanged()
                dirty.add(AndroidSection.POWER)
                main.removeCallbacks(refreshChanges)
                signalQueued = false


                task?.invalidated?.add(SCREEN)
                val off = Reading(SCREEN_ID, "Android 报告屏幕开启", "电源", "false",
                    state=DataState.CACHED, source=action, valueType="Boolean",
                    detail="本会话已收到系统熄屏通知；不是面板实测或新的查询结果")
                last.getOrPut(AndroidSection.POWER) { linkedMapOf() }[SCREEN_ID] = off
                publish(listOf(off))
                return
            }
            Intent.ACTION_SCREEN_ON -> {
                task?.invalidated?.add(SCREEN)
                screenOn = true
                dirty.add(AndroidSection.POWER)
                val power = last[AndroidSection.POWER]
                if (power?.get(SCREEN_ID)?.source == Intent.ACTION_SCREEN_OFF) {
                    power.remove(SCREEN_ID)
                    publish(listOf(Reading(SCREEN_ID, "Android 报告屏幕开启", "电源", null,
                        state=DataState.UNAVAILABLE, source=action, detail="收到亮屏通知，等待重新读取屏幕状态")))
                }
            }
            Intent.ACTION_BATTERY_CHANGED -> dirty.add(AndroidSection.BATTERY)
            @Suppress("DEPRECATION") Intent.ACTION_DEVICE_STORAGE_LOW, @Suppress("DEPRECATION") Intent.ACTION_DEVICE_STORAGE_OK -> {
                val low = action == (@Suppress("DEPRECATION") Intent.ACTION_DEVICE_STORAGE_LOW)
                if (plugs.storageLow == low) return
                plugs = plugs.copy(storageLow = low)
                discard(LOW_NOTICE)
                dirty.add(AndroidSection.STORAGE)
            }
            STORAGE_FULL, STORAGE_NOT_FULL -> {
                val full = action == STORAGE_FULL
                if (plugs.storageFull == full) return
                plugs = plugs.copy(storageFull = full)
                discard(FULL_NOTICE)
                dirty.add(AndroidSection.STORAGE)
            }
            Intent.ACTION_CONFIGURATION_CHANGED -> {
                task?.invalidated?.add(CONFIG)
                dirty.add(AndroidSection.SCREEN)
                dirty.add(AndroidSection.DISPLAY)
                dirty.add(AndroidSection.UI)
            }
            Intent.ACTION_HEADSET_PLUG -> {
                discard(WIRED)
                markAudioRoute()
            }
            BluetoothAdapter.ACTION_STATE_CHANGED -> {
                btInventoryDirty = true
                plugs = plugs.copy(a2dpPlaying = null, headsetAudio = null, adapterConnection = null)
                invalidateBonds()
                discard(BT)
                dirty.add(AndroidSection.BLUETOOTH)
                markAudioRoute()
            }
            BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED -> {

                val state = try {
                    val old = intent.getIntExtra(BluetoothAdapter.EXTRA_PREVIOUS_CONNECTION_STATE, -1)
                    val now = intent.getIntExtra(BluetoothAdapter.EXTRA_CONNECTION_STATE, -1)
                    val range = BluetoothAdapter.STATE_DISCONNECTED..BluetoothAdapter.STATE_DISCONNECTING
                    now.takeIf { old in range && it in range && old != it }
                } catch (caught: RuntimeException) {
                    ReadTrace.failure(caught)
                    null
                }


                invalidatePlayback()
                plugs = plugs.copy(adapterConnection = state, a2dpPlaying = null)
                discard(CONNECTION)
                dirty.add(AndroidSection.BLUETOOTH)
            }
            BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                btInventoryDirty = true
                invalidateBonds()
                discard(BONDS)
                dirty.add(AndroidSection.BLUETOOTH)
            }
            BluetoothAdapter.ACTION_DISCOVERY_STARTED, BluetoothAdapter.ACTION_DISCOVERY_FINISHED,
            BluetoothAdapter.ACTION_SCAN_MODE_CHANGED -> {
                discard(if (action == BluetoothAdapter.ACTION_SCAN_MODE_CHANGED) SCAN_MODE else DISCOVERY)
                dirty.add(AndroidSection.BLUETOOTH)
            }
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED, BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED,
            BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED, BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED -> {
                when (action) {
                    BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                        plugs = plugs.copy(a2dpPlaying = null)
                        invalidateBonds()
                        discard(A2DP)
                    }
                    BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED -> {
                        val state = profileState(intent, headset = false)
                        plugs = plugs.copy(a2dpPlaying = state?.let { it == BluetoothA2dp.STATE_PLAYING })
                        discard(PLAYING)
                    }
                    BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                        plugs = plugs.copy(headsetAudio = null)
                        invalidateBonds()
                        discard(HFP)
                    }
                    BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED -> {
                        plugs = plugs.copy(headsetAudio = profileState(intent, headset = true))
                        discard(SCO)
                    }
                }
                dirty.add(AndroidSection.BLUETOOTH_PROFILES)
                markAudioRoute()
            }
            UsbManager.ACTION_USB_DEVICE_ATTACHED, UsbManager.ACTION_USB_DEVICE_DETACHED,
            UsbManager.ACTION_USB_ACCESSORY_ATTACHED -> {
                usbInventoryDirty = true
                discard(USB)
                dirty.add(AndroidSection.USB)
            }

            @Suppress("DEPRECATION") ConnectivityManager.CONNECTIVITY_ACTION -> {
                discard(NETWORK)
                dirty.add(AndroidSection.NETWORK)
                dirty.add(AndroidSection.NETWORKS)
            }
            WifiManager.RSSI_CHANGED_ACTION -> wifiSignalChanged()
            WifiManager.WIFI_STATE_CHANGED_ACTION, WifiManager.NETWORK_STATE_CHANGED_ACTION -> {
                wifiSignalOnly = false
                discard(WIFI)
                dirty.add(AndroidSection.WIFI)
            }
            else -> return
        }
        scheduleChanges()
    }

    fun observeChanges() {
        if (!current() || registered != null) return
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(@Suppress("DEPRECATION") Intent.ACTION_DEVICE_STORAGE_LOW)
                addAction(@Suppress("DEPRECATION") Intent.ACTION_DEVICE_STORAGE_OK)
                addAction(STORAGE_FULL)
                addAction(STORAGE_NOT_FULL)
                addAction(Intent.ACTION_CONFIGURATION_CHANGED)
                if (enableAudio) {
                    addAction(Intent.ACTION_HEADSET_PLUG)
                    addAction(HDMI)
                    addAction(ANALOG)
                    addAction(DIGITAL)
                    addAction(USB_AUDIO)
                }
                addAction(USB_STATE)
                addAction(Intent.ACTION_DOCK_EVENT)
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
                addAction(UsbManager.ACTION_USB_ACCESSORY_ATTACHED)
                if (app.allows(Manifest.permission.BLUETOOTH)) {
                    addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                    if (FirmwareCompatibility.vendorSupported) addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
                    addAction(BluetoothAdapter.ACTION_SCAN_MODE_CHANGED)
                    addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED)
                    addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
                    addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                    if (enableAudio) {
                        addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                        addAction(BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED)
                        addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                        addAction(BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED)
                    }
                }
                if (app.allows(Manifest.permission.ACCESS_NETWORK_STATE))
                    addAction(@Suppress("DEPRECATION") ConnectivityManager.CONNECTIVITY_ACTION)
                if (app.allows(Manifest.permission.ACCESS_WIFI_STATE)) {
                    addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
                    addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
                    addAction(WifiManager.RSSI_CHANGED_ACTION)
                }
            }
            if (!current()) return

            registered = filter
            app.registerReceiver(changes, filter)
        } catch (e: RuntimeException) {
            ReadTrace.failure(e)
            releaseChanges()
            unavailable("state","系统状态通知","Android protected broadcasts",e)
            return
        }
        if (!current()) return
        try {
            displays = app.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            displays?.registerDisplayListener(changes, main)
        } catch (e: RuntimeException) {
            ReadTrace.failure(e)
            releaseDisplays()
            unavailable("display","显示器变更通知","DisplayManager",e)
        }
        if (!current()) return
        try {
            inputs = app.getSystemService(Context.INPUT_SERVICE) as? InputManager
            inputs?.registerInputDeviceListener(changes, main)
        } catch (e: RuntimeException) {
            ReadTrace.failure(e)
            releaseInputs()
            unavailable("input","输入设备变更通知","InputManager",e)
        }
        if (!enableAudio || !current() || !FirmwareCompatibility.vendorSupported) return
        try {
            val observer = PolicyChanges(main, changes)
            policy = observer
            for (uri in observer.signals.keys) {
                if (!current()) {
                    releasePolicy()
                    return
                }
                app.contentResolver.registerContentObserver(uri, false, observer)
            }
        } catch (e: RuntimeException) {
            ReadTrace.failure(e)
            releasePolicy()
            unavailable("audioPolicy","音频偏好变更通知","Settings.System",e)
        }
    }

    private fun unavailable(key: String, label: String, source: String, e: RuntimeException) {
        publish(listOf(Reading("hu.systemEvents.$key",label,"系统",null,
            state=if (e is SecurityException) DataState.DENIED else DataState.UNAVAILABLE,
            source=source,detail="未登记通知，仍可手动刷新")))
    }

    private fun releaseDisplays() {
        try { displays?.unregisterDisplayListener(changes) } catch (caught: RuntimeException) {
            ReadTrace.failure(caught)

        }
        displays = null
    }

    private fun releaseInputs() {
        try { inputs?.unregisterInputDeviceListener(changes) } catch (caught: RuntimeException) {
            ReadTrace.failure(caught)

        }
        inputs = null
    }

    private fun releasePolicy() {
        val observer = policy ?: return
        policy = null

        try { app.contentResolver.unregisterContentObserver(observer) } catch (caught: RuntimeException) {
            ReadTrace.failure(caught)

        }
    }

    fun releaseChanges() {
        changes.owner = null
        releasePolicy()
        releaseDisplays()
        releaseInputs()
        if (registered == null) return
        registered = null
        try { app.unregisterReceiver(changes) } catch (caught: RuntimeException) {
            ReadTrace.failure(caught)

        }
    }

    fun refreshSystemBefore(deadlineElapsedMillis: Long, sections: Set<AndroidSection>, trace: ReadTrace?): Subscription? {
        if (Looper.myLooper() != main.looper || !current() ||
            SystemClock.elapsedRealtime() >= deadlineElapsedMillis) {
            trace.reportSnapshot(ReadTracePhase.NOT_SENT)
            return null
        }
        val allowed = allowedSections(sections)
        val running = task
        if (allowed == null || running?.expired() == true) {
            trace.reportSnapshot(ReadTracePhase.NOT_SENT)
            return null
        }
        val check = Check(deadlineElapsedMillis, allowed, if (running != null) trace else null)
        if (running == null) {
            if (!begin(allowed, automatic = false, trace = trace)) return null
        } else {
            running.checks.add(check)
            trace.reportSnapshot(ReadTracePhase.QUEUED, sections = sections)
            if (allowed.isEmpty()) readRuntimeWhileQueued(running, check, trace)
        }
        return check
    }


    private fun readRuntimeWhileQueued(running: Request, check: Check, trace: ReadTrace?) {
        val started = SystemClock.elapsedRealtimeNanos()
        val section = AndroidSection.RUNTIME
        fun valid() = task === running && check.pending(SystemClock.elapsedRealtime())
        try {
            workers.execute {
                if (!valid()) return@execute
                val block = SystemReadings(app, null, locationDenied, selection = setOf(section),
                    enableAudio = false, trace = trace, current = ::valid).snapshot()[section] ?: return@execute
                val rows = block.values.map { it.withRequestStart(started) }
                main.post {
                    if (!valid() || !current() || rows.isEmpty()) return@post
                    val cache = last.getOrPut(section) { linkedMapOf() }
                    if (cache.values.any { it.requestStartedNanos > started }) return@post
                    for (row in rows) cache[row.id] = row
                    running.publishedSections.add(section)
                    publish(rows)
                }
            }
        } catch (_: RejectedExecutionException) {

        }
    }

    private fun merge(pending: Set<AndroidSection>?, sections: Set<AndroidSection>): Set<AndroidSection> = when {
        pending == null -> sections
        pending.isEmpty() || sections.isEmpty() -> emptySet()
        else -> pending + sections
    }


    private fun allowedSections(sections: Set<AndroidSection>): Set<AndroidSection>? =
        if (enableAudio || sections.isEmpty()) sections
        else sections.filterNot { it.isAudioSection }.toSet().takeIf { it.isNotEmpty() }

    @IgnorableReturnValue
    fun refresh(sections: Set<AndroidSection> = emptySet(), trace: ReadTrace? = ReadTraceBus.trace,
        merged: Boolean = false): Boolean {
        if (!current()) return false
        val allowed = allowedSections(sections) ?: return false
        if (Looper.myLooper() != main.looper) return main.post { refresh(sections, trace, merged) }
        if (task != null) {
            queuedMerged = queuedMerged || queued != null || merged
            queued = merge(queued, allowed)
            if (trace != null && trace !== ReadTrace.listener) {
                val keep = queuedAudit.size < MAX_QUEUED_AUDIT
                trace.reportSnapshot(ReadTracePhase.QUEUED, sections = sections, unlinked = !keep)
                if (keep) queuedAudit.add(trace)
            }
            return true
        }
        return begin(allowed, automatic = false, trace = trace, merged = merged)
    }

    @IgnorableReturnValue
    private fun begin(sections: Set<AndroidSection>, automatic: Boolean, trace: ReadTrace? = null,
                      shared: List<ReadTrace> = emptyList(), merged: Boolean = false): Boolean {
        if (sections.isEmpty()) dirty.clear() else {
            dirty.removeAll(sections)
            if (AndroidSection.BLUETOOTH in sections) dirty.remove(AndroidSection.BLUETOOTH_PROFILES)
        }

        val process = !automatic && (AndroidSection.RAM in sections || (!firstRequest && sections.isEmpty()))
        firstRequest = false
        val modeOnly = automatic && AndroidSection.USB in sections && !usbInventoryDirty
        if (sections.isEmpty() || AndroidSection.USB in sections) usbInventoryDirty = false
        val btStatusOnly = automatic && AndroidSection.BLUETOOTH in sections && !btInventoryDirty
        if (sections.isEmpty() || AndroidSection.BLUETOOTH in sections) btInventoryDirty = false


        val noticesOnly = automatic && AndroidSection.AUDIO in sections && !audioRouteDirty
        if (sections.isEmpty() || AndroidSection.AUDIO in sections) audioRouteDirty = false
        val signalFor = if (automatic && wifiSignalOnly && AndroidSection.WIFI in sections) wifiNetwork() else null
        if (sections.isEmpty() || AndroidSection.WIFI in sections) wifiSignalOnly = false
        val request = Request(app, location, locationDenied, revealIdentifiers, sections, automatic, process, plugs,
            modeOnly, btStatusOnly, noticesOnly, signalFor, enableAudio, trace ?: ReadTraceBus.trace,
            shared, merged, trace != null) { token, result, error ->
            main.post { finish(token, result, error) }
        }
        if (!automatic && sections.isEmpty()) request.progress = { section, values ->
            val completed = values.map { it.copy().withRequestStart(request.startedNanos) }
            main.post {
                if (task !== request || !current() || request.expired()) return@post
                if (section in request.publishedSections) return@post
                if (request.invalidated.any { section in it.sections }) return@post
                val cache = last.getOrPut(section) { linkedMapOf() }
                for (row in completed) cache[row.id] = row
                request.publishedSections.add(section)
                publish(completed)
            }
        }
        task = request
        if (!current()) {
            request.finishTrace(ReadTracePhase.NOT_SENT)
            stop()
            return false
        }
        main.postDelayed(timeout, LIMIT_MS)
        try { workers.execute(request) }
        catch (e: RejectedExecutionException) {
            ReadTrace.failure(e)
            finish(request, null, e); return false
        }
        return true
    }

    fun stop() {
        changes.owner = null
        val abandoned = task
        abandoned?.deliver = null
        abandoned?.progress = null
        task = null
        queued = null
        queuedMerged = false
        queuedAudit.toList().also { queuedAudit.clear() }.forEach { it.reportSnapshot(ReadTracePhase.CANCELLED) }
        main.removeCallbacksAndMessages(null)
        if (Looper.myLooper() == main.looper) last.clear()
        abandoned?.finishTrace(ReadTracePhase.CANCELLED)
        abandoned?.checks?.forEach { it.takeTrace().reportSnapshot(ReadTracePhase.CANCELLED) }
    }

    private fun blockedLocation(): Reading {
        val denied = locationDenied.get()
        return Reading(AndroidSection.GPS.stateId, "定位权限", "GPS", null,
            state=if (denied) DataState.DENIED else DataState.ERROR, source="Android",
            detail=if (denied) "本次会话定位授权失效，已清空定位数据" else "本次会话定位授权未确认，已清空定位数据")
    }

    fun revokeLocation() {
        if (!current()) return
        main.post {
            if (!current()) return@post
            val cleared = ArrayList<Reading>()
            val blocked = blockedLocation()
            val gps = last.getOrPut(AndroidSection.GPS) { linkedMapOf() }
            for (row in gps.values) {
                if (row.id != blocked.id)
                    cleared.add(row.copy(value=null, state=blocked.state, sampledAtMillis=null,
                        valueType=null, detail=blocked.detail))
            }
            gps.clear()
            gps[blocked.id] = blocked
            cleared.add(blocked)
            publish(cleared)
        }
    }

    private fun Request.status(state: DataState, note: String) =
        Reading(SNAPSHOT_ID,"Android 系统快照","系统",if (state == DataState.OK) "已返回" else null,
            state=state,source="Android system services",detail=note).withRequestStart(startedNanos)



    private fun Reading.unchangedFrom(old: Reading?): Boolean =
        old != null && state == old.state && value == old.value && sampledAtMillis == old.sampledAtMillis &&
            detail == old.detail && label == old.label && group == old.group && source == old.source &&
            unit == old.unit && valueType == old.valueType

    private var failed = false

    private fun finish(request: Request, result: SnapshotRows?, error: Exception?) {
        if (!current() || task !== request) return

        val blockedGps = if (result != null && location?.get() == false && AndroidSection.GPS in result)
            blockedLocation().withRequestStart(request.startedNanos)
        else result?.get(AndroidSection.GPS)?.get(AndroidSection.GPS.stateId)?.takeIf { it.isUnconfirmedGpsPermission() }
        val rows = if (result != null && blockedGps != null)
            result + (AndroidSection.GPS to linkedMapOf(blockedGps.id to blockedGps)) else result
        main.removeCallbacks(timeout)
        request.deliver = null
        request.progress = null
        task = null
        var next = queued
        var nextMerged = queuedMerged
        queued = null
        queuedMerged = false
        val queuedTraces = queuedAudit.toList().also { queuedAudit.clear() }
        val scope = if (request.sections.isEmpty()) "" else
            "仅刷新 " + request.sections.joinToString(", ") { it.key } + " · "


        val expired = request.expired()
        if (expired || rows == null) {
            val [state, note] = when {
                error is RejectedExecutionException -> DataState.UNAVAILABLE to "系统读取线程正在使用，可稍后手动刷新"
                error is SecurityException -> DataState.DENIED to "系统拒绝读取"
                error != null -> DataState.ERROR to error.javaClass.simpleName
                else -> DataState.UNAVAILABLE to "系统读取超过 10 秒，忽略迟到结果，可稍后手动刷新"
            }
            request.finishTrace(when {
                error is RejectedExecutionException -> ReadTracePhase.NOT_SENT
                expired || error == null -> ReadTracePhase.TIMEOUT
                else -> ReadTracePhase.FINISH
            }, if (expired) DataState.UNAVAILABLE else state)
            failed = true
            val old = ArrayList<Reading>()
            val checkingPermissions = AndroidSection.APPLICATION in request.sections
            val lostBluetooth = checkingPermissions || request.includes(AndroidSection.BLUETOOTH_PROFILES)
            if (lostBluetooth) {
                invalidateBonds()
                if (state == DataState.DENIED || !request.obsolete(CONNECTION_ID))
                    plugs = plugs.copy(adapterConnection = null)
                if (state == DataState.DENIED || !request.obsolete(PLAYING_ID))
                    plugs = plugs.copy(a2dpPlaying = null)
                if (state == DataState.DENIED || !request.obsolete(HEADSET_AUDIO_ID))
                    plugs = plugs.copy(headsetAudio = null)
            }
            for ([section, cache] in last) {
                val included = request.includes(section)
                val checkingWifi = section == AndroidSection.WIFI && section in request.sections
                if (!included && !checkingPermissions && !checkingWifi && !(lostBluetooth && section == AndroidSection.BLUETOOTH)) continue
                for (entry in cache.entries) {
                    val row = entry.value
                    if (section in request.publishedSections && row.requestStartedNanos >= request.startedNanos) continue

                    val clear = (included && row.id == "hu.input.sourceClasses") || (checkingWifi && state == DataState.DENIED) ||
                        (lostBluetooth && row.id.startsWith("hu.bt.")) ||
                        row.id.startsWith(AndroidSection.GPS.channelPrefix) ||
                        (revealIdentifiers && row.id == "hu.wifi.ssid")
                    if (!included && !clear) continue
                    val stale = when {
                        state == DataState.DENIED || clear ->
                            row.copy(value=null, state=state, detail=note, sampledAtMillis=null, valueType=null)
                        row.state == DataState.OK || row.state == DataState.CACHED || row.state == DataState.WAITING ->
                            row.copy(state=if (row.value == null) DataState.UNAVAILABLE else DataState.CACHED, detail=note)
                        else -> continue
                    }


                    entry.setValue(stale)
                    old.add(stale)
                }
            }
            appendNotices(old)
            old.add(request.status(state,scope + note))
            publish(old)
        } else {
            request.finishTrace(ReadTracePhase.FINISH, DataState.OK)
            val profiles = rows[AndroidSection.BLUETOOTH_PROFILES]
            if (profiles != null) {
                val denied = profiles[AndroidSection.BLUETOOTH_PROFILES.stateId]?.state == DataState.DENIED
                val connected = BluetoothProfile.STATE_CONNECTED.toString()


                if (!denied && !request.obsolete(A2DP_ID) && profiles[A2DP_ID]?.value != connected)
                    invalidatePlayback()
                if (plugs.a2dpPlaying != null &&
                    (denied || (!request.obsolete(PLAYING_ID) && profiles[A2DP_ID]?.value != connected)))
                    plugs = plugs.copy(a2dpPlaying = null)
                if (plugs.headsetAudio != null &&
                    (denied || (!request.obsolete(HEADSET_AUDIO_ID) && profiles[HEADSET_ID]?.value != connected)))
                    plugs = plugs.copy(headsetAudio = null)
            }

            if (AndroidSection.POWER !in dirty && !request.obsolete(SCREEN_ID)) {
                rows[AndroidSection.POWER]?.let { power ->
                    val sampled = power[SCREEN_ID]
                    val off = last[AndroidSection.POWER]?.get(SCREEN_ID)?.takeIf {
                        it.state == DataState.CACHED && it.source == Intent.ACTION_SCREEN_OFF && it.value == "false"
                    }
                    if (sampled?.state == DataState.UNAVAILABLE && off != null) {
                        power[SCREEN_ID] = off
                        screenOn = false
                    } else screenOn = sampled?.takeIf { it.state == DataState.OK }?.value?.toBooleanStrictOrNull()
                }
            }
            val updates = ArrayList<Reading>(if (request.automatic) 8 else rows.values.sumOf { it.size } + 1)


            val deniedPrefixes = request.deniedPrefixes
            val bt = AndroidSection.BLUETOOTH
            val adapter = rows[bt]


            val lostAdapter = adapter == null && profiles != null &&
                profiles[A2DP_ID]?.value == null && profiles[HEADSET_ID]?.value == null
            val ready = adapter != null && adapter["hu.bt.enabled"]?.value == "true"
            val adapterUnavailable = lostAdapter || (adapter != null && !ready)
            if (plugs.adapterConnection != null && (bt.channelPrefix in deniedPrefixes ||
                    (adapterUnavailable && !request.obsolete(CONNECTION_ID)))) plugs = plugs.copy(adapterConnection = null)
            if (adapterUnavailable && bt.channelPrefix !in deniedPrefixes &&
                !request.obsolete("hu.bt.enabled")) invalidateBonds()
            var removed: ArrayList<Reading>? = null
            for ([section, cache] in last) {
                val included = request.includes(section) || (lostAdapter && section == bt)

                if (section == bt && request.bluetoothStatusOnly && ready && bt.channelPrefix !in deniedPrefixes) continue
                val blocked = if (section == AndroidSection.GPS) blockedGps else null
                if (!included && blocked == null && deniedPrefixes.none {
                        section.channelPrefix.startsWith(it) || it.startsWith(section.channelPrefix)
                    }) continue
                val block = rows[section]
                val previous = cache.values.iterator()
                while (previous.hasNext()) {
                    val row = previous.next()
                    if (block != null && row.id in block) continue
                    val denied = deniedPrefixes.any { row.id.startsWith(it) }
                    if (blocked == null && !denied && (!included || request.obsolete(row.id))) continue
                    if (removed == null) removed = ArrayList()
                    val state = blocked?.state ?: if (denied) DataState.DENIED else DataState.UNAVAILABLE
                    val note = blocked?.detail ?: if (denied) "系统拒绝本次读取" else "本次快照无此字段"
                    removed.add(row.copy(value=null, state=state, sampledAtMillis=null, valueType=null, detail=note))
                    previous.remove()
                }
            }
            for ([section, block] in rows) {

                val affected = request.invalidated.any { section in it.sections }
                if (!request.automatic && !affected && request.includes(section)) {

                    if (section !in request.publishedSections) {
                        last[section] = block
                        updates.addAll(block.values)
                    }
                    continue
                }
                val cache = last.getOrPut(section) { linkedMapOf() }

                fun changedNotice(id: String) = request.automatic && section == AndroidSection.BLUETOOTH_PROFILES &&
                    !request.obsolete(id) && block[id]?.value != null && block[id]?.value != cache[id]?.value
                val pairA2dp = changedNotice(PLAYING_ID)
                val pairHeadset = changedNotice(HEADSET_AUDIO_ID)
                for ([id, row] in block) {
                    if (affected && row !== blockedGps && row.state != DataState.DENIED && request.obsolete(id)) continue
                    val pair = (pairA2dp && id == A2DP_ID) || (pairHeadset && id == HEADSET_ID)
                    if (request.automatic && !pair && row.unchangedFrom(cache[id])) continue
                    cache[id] = row
                    updates.add(row)
                }
            }
            if (removed != null) updates.addAll(removed)
            appendNotices(updates)
            if (updates.isNotEmpty() || failed || !request.automatic) {
                failed = false
                updates.add(request.status(DataState.OK,scope + "各项可用性和权限见对应记录"))
                publish(updates)
            }
        }


        var nextTrace: ReadTrace? = queuedTraces.firstOrNull()
        val sharedNext = ArrayList(queuedTraces.drop(1))
        if (request.checks.isNotEmpty()) {
            val live = current()
            val succeeded = live && error == null && rows != null && !request.expired()
            val now = SystemClock.elapsedRealtime()
            val running = task
            for (check in request.checks) {
                if (!check.pending(now)) {
                    check.takeTrace().reportSnapshot(ReadTracePhase.NOT_SENT)
                    continue
                }
                if (!succeeded) {
                    check.takeTrace().reportSnapshot(if (live) ReadTracePhase.NOT_SENT else ReadTracePhase.CANCELLED)
                    continue
                }
                if (running == null) {
                    val pending = next
                    val covered = pending != null && (pending.isEmpty() ||
                        check.sections.isNotEmpty() && check.sections.all {
                            it in pending || (enableAudio && it == AndroidSection.BLUETOOTH_PROFILES &&
                                AndroidSection.BLUETOOTH in pending)
                        })
                    check.takeTrace()?.let {
                        if (covered || nextTrace != null) sharedNext.add(it) else nextTrace = it
                    }
                    nextMerged = nextMerged || pending != null
                    next = merge(pending, check.sections)
                    continue
                }
                val covered = !running.automatic && (running.sections.isEmpty() ||
                    check.sections.isNotEmpty() && check.sections.all(running::includes))
                if (!covered) running.checks.add(check)
                else check.takeTrace()?.let { running.sharedTraces.add(it) }
            }
        }
        if (next != null) {
            val permitted = allowedSections(next)
            if (nextTrace == null && sharedNext.isEmpty() && !nextMerged) refresh(next)
            else if (permitted != null && current() && task == null)
                begin(permitted, automatic = false, trace = nextTrace, shared = sharedNext, merged = nextMerged)
            else {
                val queuedAgain = refresh(next, ReadTrace.listener, merged = nextMerged)
                val phase = if (queuedAgain) ReadTracePhase.QUEUED else ReadTracePhase.NOT_SENT
                nextTrace.reportSnapshot(phase, unlinked = queuedAgain)
                sharedNext.forEach { it.reportSnapshot(phase, unlinked = queuedAgain) }
            }
        }
        scheduleChanges()
    }
}
