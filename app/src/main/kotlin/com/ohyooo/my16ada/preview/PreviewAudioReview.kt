package com.ohyooo.my16ada.preview

import android.app.Dialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.view.ViewStub
import android.view.WindowManager
import android.widget.FrameLayout
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.databinding.AudioObservationPanelBinding
import com.ohyooo.my16ada.databinding.ScreenFmRadioBinding
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.preview.audio.AudioPageRenderer
import com.ohyooo.my16ada.preview.audio.AudioPageUi
import com.ohyooo.my16ada.preview.audio.AudioWidgets
import com.ohyooo.my16ada.preview.audio.FmControls
import com.ohyooo.my16ada.preview.audio.RadioReadout
import com.ohyooo.my16ada.preview.session.SessionRepository
import com.ohyooo.my16ada.preview.ui.previewMessageDialog
import com.ohyooo.my16ada.sdk.CatalogCaller
import com.ohyooo.my16ada.sdk.ContextAudioRead
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.FirmwareCompatibility
import com.ohyooo.my16ada.sdk.InterfaceCatalog
import com.ohyooo.my16ada.sdk.My16Ada
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.Subscription
import com.ohyooo.my16ada.sdk.audio.AudioCommand
import com.ohyooo.my16ada.sdk.audio.AudioResult
import com.ohyooo.my16ada.sdk.audio.AudioSource
import com.ohyooo.my16ada.sdk.audio.AudioStatus
import com.ohyooo.my16ada.sdk.audio.RadioDigital
import com.ohyooo.my16ada.sdk.headunit.HeadUnitProvider
import com.ohyooo.my16ada.sdk.vehicle.TunerDecoder
import com.ohyooo.my16ada.sdk.vehicle.VehicleProvider
import java.math.BigDecimal

internal class PreviewAudioReview(
    private val host: PreviewActivity,
    private val live: SessionRepository,
    private val redraw: () -> Unit,
    private val openTuneDialog: (ReviewRoute) -> Unit,
) {
    private class Fm(val vehicle: InterfaceCatalog, val catalog: InterfaceCatalog, val until: Long) {
        var subscription: Subscription? = null
        var vehicleLifetime: Subscription? = null
        var waiting = true
        var station: FmStation? = null
        var frequency: FmFrequency? = null
        var passivePs: PassivePs? = null
        var psAfter = 0L
    }
    private data class FmStation(val khz: Int, val pi: Int, val registration: Long, val at: Long)
    private data class PassivePs(val name: String, val at: Long)
    private data class FmFrequency(val khz: Int, val at: Long, val observedAtMillis: Long)
    private data class Ambient(
        val session: Fm, val status: AudioStatus, val elapsed: Long, val wall: Long, val textFocusEpoch: Long?,
    )
    private data class Consent(val command: AudioCommand, val source: Ambient, val expires: Long)
    private class Request(
        val read: ContextAudioRead, val command: AudioCommand?, val source: Ambient?, val focusEpoch: Long,
    )
    private data class AcceptedFmUi(
        val radio: RadioReadout,
        val controls: FmControls,
    )

    private class SurfaceInputs(
        val observation: Ambient, val focused: Boolean, val focusEpoch: Long, val textAfter: Long,
        val station: FmStation?, val passivePs: PassivePs?, val superseded: Boolean?,
    ) {
        fun matches(current: Ambient, focused: Boolean, focusEpoch: Long, textAfter: Long): Boolean =
            observation === current && this.focused == focused && this.focusEpoch == focusEpoch &&
                this.textAfter == textAfter && station === current.session.station && passivePs === current.session.passivePs &&
                superseded == current.status.textReceipt?.superseded
    }

    private val main = Handler(Looper.getMainLooper())
    private var route: ReviewRoute? = null
    private var resumed = false
    private var fmSession: Fm? = null
    private var observation: Ambient? = null
    private var inFlight: Request? = null
    private var consent: Consent? = null
    private var textDialog: Dialog? = null
    private var textAfter = 0L
    private var focusEpoch = 0L
    private var surface: AcceptedFmUi? = null
    private var surfaceInputs: SurfaceInputs? = null
    private var activeFmWidgets: AudioWidgets? = null
    private var textDeadline: Long? = null
    private val textExpiry = Runnable {
        textDeadline = null
        surfaceChanged()
    }
    private var localDialog: Dialog? = null
    private var stateLabel = R.string.audio_refresh_first
    private var detail: String? = null
    private var cacheType: ContextAudioRead? = null
    private val connectionTimeout = Runnable {
        if (fmSession?.waiting == true) {
            invalidate(R.string.audio_existing_service_unavailable)
            surfaceChanged()
        }
    }

    fun resume() { resumed = true }

    fun pause() {
        resumed = false
        invalidate(R.string.audio_refresh_first)
    }

    fun disconnect() = invalidate(R.string.audio_needs_session)

    fun selectRoute(id: ReviewRoute?) {
        val next = id?.takeIf { it in PAGES }
        if (route == next) return
        route = next
        invalidate(R.string.audio_refresh_first)
    }


    private fun refreshFm() {
        val vehicle = live.diagnosticCatalog ?: return
        if (route != FM_RADIO || block() != null || !foreground() || inFlight != null) return
        val connected = fmSession
        if (connected != null && connected.vehicle === vehicle) {
            if (!connected.waiting) send(connected)
            return
        }
        invalidate(R.string.audio_pending_read)
        try {

            val sdk = My16Ada(host, listOf(VehicleProvider.forFmSafetyChecks(), HeadUnitProvider.forFm()))
            val fm = Fm(vehicle, sdk.catalog, SystemClock.elapsedRealtime() + CONNECTION_MILLIS)
            fmSession = fm
            fm.vehicleLifetime = vehicle.observeChanges(CatalogCaller.AUDIO_OBSERVER, false) { rows ->
                if (fmSession === fm && (rows.isEmpty() || live.diagnosticCatalog !== vehicle)) {
                    invalidate(R.string.audio_needs_session)
                    surfaceChanged()
                }
            }
            fm.subscription = fm.catalog.observeChanges(CatalogCaller.AUDIO_OBSERVER, false) { onReadings(fm, it) }
            if (fm.catalog.startSession(CatalogCaller.AUDIO_SCREEN))
                main.postDelayed(connectionTimeout, CONNECTION_MILLIS)
            else invalidate(R.string.audio_request_not_sent)
        } catch (e: RuntimeException) {
            android.util.Log.w("PreviewAudioReview", "FM session start failed", e)
            invalidate(R.string.drive_live_error)
        }
        surfaceChanged()
    }

    private fun onReadings(fm: Fm, rows: List<Reading>) {
        if (fmSession !== fm) return
        val av = rows.lastOrNull { it.id == AV_STATE }?.state
        val owned = owned(fm)
        val frequencyChanged = owned && capturePassiveFrequency(fm, rows)
        val psChanged = owned && capturePassivePs(fm, rows)
        if (rows.isEmpty() || !owned) {
            invalidate(R.string.audio_state_changed)
        } else if (fm.waiting) {
            if (av == null || av == DataState.WAITING) return
            main.removeCallbacks(connectionTimeout)
            fm.waiting = false

            if (av == DataState.OK && SystemClock.elapsedRealtime() < fm.until && foreground()) {
                send(fm)
                return
            }
            invalidate(if (av == DataState.OK) R.string.audio_refresh_first else resultLabel(av))
        } else {
            val request = inFlight
            val origin = observation ?: request?.source
            if (av != null && av != DataState.OK) {
                invalidate(resultLabel(av))
            } else if (origin != null && ((request == null && fm.catalog.audioObservationInvalidated()) ||
                    rows.any { row ->
                        val newer = row.callbackReceipt?.let { it.receivedAtElapsedMillis > origin.elapsed }
                            ?: (row.observedAtMillis >= origin.wall)
                        newer && (row.id == "vehicle.mitsubishi.connection" &&
                            row.state != DataState.OK && row.state != DataState.CACHED ||
                            row.id.startsWith("hu.av.") && origin.status.invalidatedBy(row) &&
                            (request?.command?.let(::isStep) != true || row.id in SOURCE_GUARDS))
                    })) {

                revokeObservation(fm, R.string.audio_state_changed)
            } else if (!frequencyChanged && !psChanged && rows.none { it.id == "$AV_TEXT.text" }) return
        }
        surfaceChanged()
    }

    fun clearTuneConsent() { consent = null }

    fun tuneContext(page: ReviewRoute): String? {
        val grant = consent ?: return null
        if (grant.command != stepDirection(page) || !isCurrent(grant.source) ||
            SystemClock.elapsedRealtime() >= grant.expires) return null
        val frequency = frequency(grant.source.status, host) ?: return null
        return host.getString(R.string.audio_current, sourceLabel(grant.source.status.source), frequency)
    }

    fun confirmTune(page: ReviewRoute, dialogFocused: Boolean) {
        val grant = consent.also { consent = null } ?: return
        if (!dialogFocused || route != FM_RADIO || grant.command != stepDirection(page) ||
            SystemClock.elapsedRealtime() >= grant.expires || !allowed(grant.command, grant.source)) {
            invalidate(R.string.audio_step_expired)
            surfaceChanged()
            return
        }
        send(grant.source.session, grant.command, grant.source)
    }

    private fun prepareTune(command: AudioCommand) {
        val now = observation ?: return
        if (!foreground() || !allowed(command, now)) return
        consent = Consent(command, now, SystemClock.elapsedRealtime() + CONSENT_MILLIS)
        openTuneDialog(if (command == AudioCommand.TUNE_UP) STEP_FM_UP else STEP_FM_DOWN)
    }

    private fun confirmTextRead(command: AudioCommand) {
        val current = observation ?: return
        if (!foreground() || !allowed(command, current) || textDialog != null) return
        val label = when (command) {
            AudioCommand.REQUEST_STATION_NAME -> R.string.audio_station_name
            AudioCommand.REQUEST_RADIO_TEXT_A -> R.string.audio_text_a
            AudioCommand.REQUEST_RADIO_TEXT_B -> R.string.audio_text_b
            else -> return
        }
        val frequency = frequency(current.status, host) ?: return
        val expires = SystemClock.elapsedRealtime() + CONSENT_MILLIS
        lateinit var dialog: Dialog
        dialog = previewMessageDialog(host, host.getString(R.string.audio_text_confirmation, frequency),
            title = label, negative = android.R.string.cancel, onConfirm = {
                if (textDialog === dialog && dialog.window?.decorView?.hasWindowFocus() == true &&
                    SystemClock.elapsedRealtime() < expires && allowed(command, current)) {
                    send(current.session, command, current)
                } else {
                    invalidate(R.string.audio_text_expired)
                    surfaceChanged()
                }
            })
        textDialog = dialog
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnDismissListener { if (textDialog === dialog) textDialog = null }
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        for (id in listOf(R.id.alert_positive, R.id.alert_negative)) {
            val button: View = checkNotNull(dialog.findViewById(id))
            button.isSoundEffectsEnabled = false
            button.filterTouchesWhenObscured = true
        }
    }

    private fun readCache(read: ContextAudioRead) {
        val current = observation ?: return
        if (foreground() && canRead(read, current)) send(current.session, origin = current, read = read)
    }

    private fun send(
        fm: Fm,
        command: AudioCommand? = null,
        origin: Ambient? = null,
        read: ContextAudioRead = ContextAudioRead.STATUS,
    ) {
        if (!owned(fm) || block() != null || inFlight != null || fm.waiting) return
        if (command == null && !foreground()) return
        if (command != null && (origin == null || !allowed(command, origin))) return
        if (read != ContextAudioRead.STATUS && (origin == null || !canRead(read, origin))) return
        val request = Request(read, command, origin, focusEpoch)
        inFlight = request
        if (command != null) {
            fm.psAfter = SystemClock.elapsedRealtime()
            fm.passivePs = null
            if (isStep(command)) fm.station = null
        }
        observation = null
        detail = null
        cacheType = null
        stateLabel = if (command?.let(::isStep) == true) R.string.audio_pending_step else R.string.audio_pending_read
        surfaceChanged()
        val reply: (AudioResult) -> Unit = { result ->
            if (inFlight === request && owned(fm)) {
                inFlight = null
                receive(fm, request, result)
                surfaceChanged()
            }
        }
        val queued = if (command == null)
            fm.catalog.readAudio(CatalogCaller.AUDIO_SCREEN, read, reply)
        else fm.catalog.executeAudio(CatalogCaller.AUDIO_COMMAND, command, reply)
        if (!queued) {
            inFlight = null
            revokeObservation(fm, R.string.audio_request_not_sent)
            surfaceChanged()
        }
    }

    private fun receive(fm: Fm, request: Request, result: AudioResult) {
        val next = result.status?.takeIf { result.state == DataState.OK && it.currentSource && it.source == AudioSource.FM }
        val command = request.command
        val prior = request.source?.status
        val sameStation = prior != null && next != null && prior.frequencyKHz != null &&
            prior.frequencyKHz == next.frequencyKHz && prior.currentPreset == next.currentPreset &&
            prior.radio?.multicastCode == next.radio?.multicastCode && prior.radio?.rds?.piCode == next.radio?.rds?.piCode
        val matched = when {
            next == null -> false
            command != null && isStep(command) -> matchedStep(command == AudioCommand.TUNE_UP, prior?.frequencyKHz, next.frequencyKHz)


            command != null -> sameStation && request.focusEpoch == focusEpoch && next.confirmedText(command) != null
            request.read == ContextAudioRead.STATUS -> true
            !sameStation -> false
            request.read == ContextAudioRead.PRESETS -> next.canReadPresets
            else -> next.canReadStations
        }
        if (command != null) fm.psAfter = SystemClock.elapsedRealtime()
        if (next != null && matched) {
            val now = SystemClock.elapsedRealtime()
            val wall = System.currentTimeMillis()
            val textEpoch = request.focusEpoch.takeIf { command != null && !isStep(command) }
            observation = Ambient(fm, next, now, wall, textEpoch)
            next.frequencyKHz?.takeIf { TunerDecoder.displayableFrequency(0, it) }?.let {
                fm.frequency = FmFrequency(it, now, wall)
            }
            cacheType = request.read.takeUnless { it == ContextAudioRead.STATUS }
            stateLabel = when {
                command != null && isStep(command) -> R.string.audio_tune_feedback
                command != null -> R.string.audio_text_received
                cacheType != null -> R.string.audio_cache_only
                else -> R.string.audio_ready
            }
            if (cacheType != null) showDetails()
        } else {
            val label = if (result.state == DataState.OK && (command != null || request.read != ContextAudioRead.STATUS))
                R.string.audio_waiting_confirmation else resultLabel(result.state)
            if (result.state == DataState.DENIED || result.state == DataState.UNSUPPORTED) invalidate(label)
            else revokeObservation(fm, label)
            detail = result.detail.takeIf { it.isNotBlank() }
        }
    }

    private fun resultLabel(state: DataState): Int = when (state) {
        DataState.OK -> R.string.audio_no_current_source
        DataState.DENIED -> R.string.audio_permission_denied
        DataState.INVALID -> R.string.drive_live_invalid
        DataState.ERROR -> R.string.drive_live_error
        DataState.UNSUPPORTED -> R.string.audio_device_unsupported
        DataState.UNAVAILABLE -> R.string.audio_existing_service_unavailable
        else -> R.string.audio_waiting_confirmation
    }

    private fun invalidate(label: Int) {
        val fm = fmSession
        fmSession = null
        main.removeCallbacks(connectionTimeout)
        clearObservation(label)
        if (fm != null) {
            try {
                try {
                    fm.vehicleLifetime?.cancel()
                } finally {
                    fm.subscription?.cancel()
                }
            } finally {
                fm.catalog.stopSession(CatalogCaller.AUDIO_SCREEN)
            }
        }
    }

    private fun revokeObservation(fm: Fm, label: Int) {
        val pending = inFlight != null
        fm.passivePs = null
        fm.psAfter = SystemClock.elapsedRealtime()
        clearObservation(label)
        if (pending) fm.catalog.cancelAudio(CatalogCaller.AUDIO_SCREEN)
    }

    private fun clearObservation(label: Int) {
        main.removeCallbacks(textExpiry)
        textDeadline = null
        surface = null
        surfaceInputs = null
        clearPaintedText()
        activeFmWidgets = null
        observation = null
        inFlight = null
        consent = null
        detail = null
        cacheType = null
        stateLabel = label
        textDialog?.dismiss()
        localDialog?.dismiss()
    }

    private fun foreground(): Boolean = resumed && !host.isFinishing && host.hasWindowFocus()
    private fun owned(fm: Fm, catalog: InterfaceCatalog? = live.diagnosticCatalog): Boolean =
        fmSession === fm && route == FM_RADIO && resumed && !host.isFinishing && catalog === fm.vehicle

    private fun block(catalog: InterfaceCatalog? = live.diagnosticCatalog): Int? = when {
        catalog == null -> R.string.audio_needs_session
        !FirmwareCompatibility.vendorSupported -> R.string.audio_device_unsupported
        route != FM_RADIO -> R.string.audio_published_only
        else -> null
    }

    private fun isCurrent(current: Ambient): Boolean = observation === current && owned(current.session) &&
        !current.session.catalog.audioObservationInvalidated()

    private fun commandAvailable(command: AudioCommand, source: Ambient): Boolean =
        (isStep(command) || source.status.permitsText(command)) && command in source.status.available

    private fun allowed(command: AudioCommand, source: Ambient): Boolean =
        route == FM_RADIO && block() == null && inFlight == null && isCurrent(source) && commandAvailable(command, source)

    private fun readAvailable(read: ContextAudioRead, source: Ambient): Boolean = when (read) {
        ContextAudioRead.PRESETS -> source.status.canReadPresets
        ContextAudioRead.STATIONS -> source.status.canReadStations
        ContextAudioRead.STATUS -> false
    }

    private fun canRead(read: ContextAudioRead, source: Ambient): Boolean =
        route == FM_RADIO && block() == null && inFlight == null && isCurrent(source) && readAvailable(read, source)


    private fun capturePassiveFrequency(fm: Fm, rows: List<Reading>): Boolean {
        val previous = fm.frequency
        val report = rows.lastOrNull { it.id == AV_RADIO }
        val band = rows.lastOrNull { it.id == "$AV_RADIO.1" }
        val carrier = rows.lastOrNull { it.id == "$AV_RADIO.2" }
        val receipt = carrier?.callbackReceipt
        val frequency = carrier?.value?.toIntOrNull()
        if (carrier != null && frequency != null && receipt != null &&
            carrier.state == DataState.OK && carrier.unit == "kHz" && carrier.hasCallbackProof() &&
            receipt.receivedAtElapsedMillis >= (previous?.at ?: 0L) &&
            rows.sameFrame("$AV_RADIO.0", carrier) == TunerDecoder.RadioStatus.NORMAL.code.toString() &&
            rows.sameFrame("$AV_RADIO.1", carrier) == "0" && TunerDecoder.displayableFrequency(0, frequency)
        ) {
            fm.frequency = FmFrequency(frequency, receipt.receivedAtElapsedMillis, carrier.observedAtMillis)
        } else if (report?.let { !it.audioReadable() } == true ||
            band?.let { it.state == DataState.OK && it.value != "0" } == true ||
            carrier?.let { !it.audioReadable() } == true
        ) fm.frequency = null
        return previous != fm.frequency
    }

    private fun capturePassivePs(fm: Fm, rows: List<Reading>): Boolean {
        val old = fm.passivePs
        val carrier = rows.lastOrNull { it.id == "$AV_RADIO.2" }
        if (carrier != null || rows.any { it.id == AV_RADIO && !it.audioReadable() }) {
            val receipt = carrier?.callbackReceipt
            val khz = carrier?.value?.toIntOrNull()
            val pi = carrier?.let { rows.sameFrame("$AV_RADIO.pi", it) }?.toIntOrNull()
            val before = fm.station
            val rds = carrier?.let { rows.sameFrame("$AV_RADIO.rds", it) }
            val station = if (carrier != null && receipt != null && khz != null && pi != null && pi in 1..65534 &&
                carrier.state == DataState.OK && carrier.hasCallbackProof() &&
                carrier.unit == "kHz" && TunerDecoder.displayableFrequency(0, khz) &&
                rows.sameFrame("$AV_RADIO.0", carrier) == TunerDecoder.RadioStatus.NORMAL.code.toString() &&
                rows.sameFrame("$AV_RADIO.1", carrier) == "0" &&
                rows.sameFrame("$AV_RADIO.channel", carrier) == "0" &&
                rows.sameFrame("$AV_RADIO.digital", carrier) == "0" &&
                rows.sameFrame("$AV_RADIO.ps", carrier) == "0" && (rds == "1" || rds == "2")) {
                FmStation(khz, pi, receipt.registeredAtElapsedMillis, receipt.receivedAtElapsedMillis)
            } else null
            if (station == null || before == null || station.khz != before.khz || station.pi != before.pi ||
                station.registration != before.registration) {
                fm.station = station
                fm.passivePs = null
            }
        }
        val station = fm.station ?: return fm.passivePs != old
        val text = rows.lastOrNull { it.id == "$AV_TEXT.text" } ?: return fm.passivePs != old
        val receipt = text.callbackReceipt ?: return fm.passivePs != old
        val at = receipt.receivedAtElapsedMillis
        if (!foreground() || inFlight?.command != null || !text.hasCallbackProof() ||
            receipt.registeredAtElapsedMillis != station.registration ||
            at <= maxOf(station.at, fm.psAfter, old?.at ?: 0L) ||
            SystemClock.elapsedRealtime() - at !in 0L until TEXT_MILLIS ||
            rows.sameFrame("$AV_TEXT.0", text)?.toIntOrNull() != station.khz ||
            rows.sameFrame("$AV_TEXT.1", text) != "0") return fm.passivePs != old
        fm.passivePs = text.value?.takeIf { text.state == DataState.OK }?.let { cleanFmText(it, 8) }?.let { PassivePs(it, at) }
        return fm.passivePs != old
    }

    private fun showDetails() {
        if (!foreground() || inFlight != null) return
        val current = observation?.takeIf(::isCurrent) ?: return
        val facts = current.session.catalog.audioFacts(CatalogCaller.AUDIO_SCREEN, current.elapsed)
        localDialog?.dismiss()

        val detailStatus = current.status.copy(programService = null, radioTextA = null, radioTextB = null, textReceipt = null)
        val dialog = previewMessageDialog(host, audioDetails(host, FM_RADIO, detailStatus, facts, cacheType),
            title = R.string.audio_details)
        localDialog = dialog
        dialog.setOnDismissListener { if (localDialog === dialog) localDialog = null }
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
    }

    private fun surfaceChanged() {
        updateSurface(force = true)
        redraw()
    }


    @IgnorableReturnValue
    fun updateSurface(force: Boolean = false): Boolean {
        if (route != FM_RADIO) return false
        val previousLease = fmSession
        val previous = surface
        if (fmSession?.let { live.diagnosticCatalog !== it.vehicle } == true)
            invalidate(R.string.audio_needs_session)
        val before = observation
        if (before != null && !isCurrent(before)) revokeObservation(before.session, R.string.audio_state_changed)
        val current = observation
        val now = if (current != null) SystemClock.elapsedRealtime() else 0L
        val focused = current != null && foreground()


        if (!force && current != null && previous != null &&
            surfaceInputs?.matches(current, focused, focusEpoch, textAfter) == true &&
            textDeadline?.let { now >= it } != true) return previousLease !== fmSession
        surfaceInputs = current?.let {
            SurfaceInputs(it, focused, focusEpoch, textAfter, it.session.station, it.session.passivePs,
                it.status.textReceipt?.superseded)
        }
        val active = current?.takeIf { focused && it.textFocusEpoch == focusEpoch && now - it.elapsed in 0L until TEXT_MILLIS }
        val ps = if (focused && current.status.permitsText(AudioCommand.REQUEST_STATION_NAME)) {
            val station = current.session.station
            current.session.passivePs?.takeIf {
                station != null && station.khz == current.status.frequencyKHz && station.pi == current.status.radio?.rds?.piCode &&
                    it.at > textAfter && now - it.at in 0L until TEXT_MILLIS
            }
        } else null
        val activeName = active?.status?.confirmedText(AudioCommand.REQUEST_STATION_NAME)
        val textA = active?.status?.confirmedText(AudioCommand.REQUEST_RADIO_TEXT_A)
        val textB = active?.status?.confirmedText(AudioCommand.REQUEST_RADIO_TEXT_B)
        val activeUntil = if (active != null && (activeName != null || textA != null || textB != null))
            active.elapsed + TEXT_MILLIS else Long.MAX_VALUE
        val passiveUntil = if (activeName == null && ps != null) ps.at + TEXT_MILLIS else Long.MAX_VALUE
        val deadline = minOf(activeUntil, passiveUntil).takeUnless { it == Long.MAX_VALUE }
        if (textDeadline != deadline) {
            main.removeCallbacks(textExpiry)
            textDeadline = deadline
            if (deadline != null) main.postDelayed(textExpiry, (deadline - now).coerceAtLeast(1L))
        }
        val stationName = activeName ?: ps?.name
        surface = current?.let { accepted ->
            val radio = with(accepted.status) {
                RadioReadout(R.string.trip_fm_frequency,
                    if (frequencyKHz != null) R.string.audio_ready else R.string.audio_no_current_source,
                    frequencyKHz, signalDb = tuner?.mainDb?.takeIf(Float::isFinite),
                    stationName = stationName, textA = textA, textB = textB)
            }
            AcceptedFmUi(radio, FmControls(
                commandAvailable(AudioCommand.TUNE_UP, accepted),
                commandAvailable(AudioCommand.TUNE_DOWN, accepted),
                readAvailable(ContextAudioRead.PRESETS, accepted),
                readAvailable(ContextAudioRead.STATIONS, accepted),
                commandAvailable(AudioCommand.REQUEST_STATION_NAME, accepted),
                commandAvailable(AudioCommand.REQUEST_RADIO_TEXT_A, accepted),
                commandAvailable(AudioCommand.REQUEST_RADIO_TEXT_B, accepted),
            ))
        }
        return previousLease !== fmSession || previous != surface
    }

    private fun pageUi(page: ReviewRoute, published: FmPublishedUi?): AudioPageUi {
        val catalog = live.diagnosticCatalog
        val blocked = block(catalog)
        val idle = resumed && blocked == null && inFlight == null
        val session = fmSession
        val lease = session?.takeIf { owned(it, catalog) }
        val current = if (idle && lease != null) surface else null
        val controls = current?.controls
        val focused = page == FM_RADIO && foreground()
        val ordinary = published ?: FmPublishedUi.Empty

        val radio = if (page != FM_RADIO) null else current?.radio?.let { display ->
            val expiry = textDeadline

            if (expiry != null && (!focused || SystemClock.elapsedRealtime() >= expiry))
                display.copy(stationName = null, textA = null, textB = null)
            else display
        } ?: ordinary.takeIf { it.khz != null }?.let {
            RadioReadout(it.title, it.status, it.khz, it.cachedAtMillis)
        } ?: lease?.frequency?.let {

            RadioReadout(ordinary.title,
                if (ordinary.status != R.string.trip_no_read) ordinary.status
                else if (ordinary.title == R.string.trip_fm_frequency) R.string.trip_live_cached
                else R.string.trip_await_source,
                it.khz, cachedAtMillis = it.observedAtMillis)
        } ?: ordinary.let {
            RadioReadout(it.title, it.status, it.khz, it.cachedAtMillis)
        }
        val reason = if (controls?.stepUp == true || controls?.stepDown == true) R.string.audio_parking_confirm
            else blocked ?: R.string.audio_read_only
        return AudioPageUi(blocked ?: stateLabel, if (blocked == null) detail else null, idle && session?.waiting != true,
            controls, focused && controls != null, reason, radio)
    }

    fun render(root: View, page: ReviewRoute, published: FmPublishedUi?) {
        if (page !in PAGES) return
        val widgets = root.getTag(R.id.audio_review_binding) as? AudioWidgets ?: bind(root, page).also {
            root.setTag(R.id.audio_review_binding, it)
        }
        if (widgets.fm != null) activeFmWidgets = widgets
        renderer.render(widgets, pageUi(page, published))
    }

    private val renderer = AudioPageRenderer(host)

    private fun clearPaintedText() {
        activeFmWidgets?.let(renderer::clearPaintedText)
    }

    private fun bind(root: View, page: ReviewRoute): AudioWidgets {
        val fm = if (page == FM_RADIO) ScreenFmRadioBinding.bind(root) else null
        val panel = if (fm != null) fm.fmAudioPanel else {
            val stub: ViewStub = requireNotNull(root.findViewById(R.id.directory_audio_panel))
            AudioObservationPanelBinding.bind(stub.inflate())
        }
        if (fm == null) {
            panel.audioRefresh.setText(R.string.audio_refresh_unavailable)
        } else {
            renderer.initialize(fm)
            fm.root.audioWindowFocus = { focused ->
                if (route == FM_RADIO) {
                    if (!focused) {
                        focusEpoch++
                        textAfter = SystemClock.elapsedRealtime()
                        fmSession?.let { it.psAfter = textAfter; it.passivePs = null }
                        clearPaintedText()
                    }
                    surfaceChanged()
                }
            }
            panel.audioRefresh.setOnClickListener { refreshFm() }
            panel.audioDetails.setOnClickListener { showDetails() }
            fm.fmUp.setOnClickListener { prepareTune(AudioCommand.TUNE_UP) }
            fm.fmDown.setOnClickListener { prepareTune(AudioCommand.TUNE_DOWN) }
            fm.audioReadPresets.setOnClickListener { readCache(ContextAudioRead.PRESETS) }
            fm.audioReadStations.setOnClickListener { readCache(ContextAudioRead.STATIONS) }
            fm.audioReadPs.setOnClickListener { confirmTextRead(AudioCommand.REQUEST_STATION_NAME) }
            fm.audioReadTextA.setOnClickListener { confirmTextRead(AudioCommand.REQUEST_RADIO_TEXT_A) }
            fm.audioReadTextB.setOnClickListener { confirmTextRead(AudioCommand.REQUEST_RADIO_TEXT_B) }
        }
        return AudioWidgets(panel, fm)
    }

    private companion object {
        const val CONSENT_MILLIS = 5000L
        const val CONNECTION_MILLIS = 5000L
        const val TEXT_MILLIS = 8_000L
        const val AV_STATE = "hu.av.state"
        const val AV_SOURCE = "hu.av.76"
        const val AV_RADIO = "hu.av.1.event.3"
        const val AV_TEXT = "hu.av.1.event.8"
        val PAGES = setOf(FM_RADIO, DIGITAL_RADIO, MEDIA_AUDIO, AUDIO_SETTINGS)
        val SOURCE_GUARDS = setOf("hu.av.13", "hu.av.76", "hu.av.186", "hu.av.1.event.3.1")
    }
}


public class PreviewFmSurface public constructor(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    internal var audioWindowFocus: ((Boolean) -> Unit)? = null

    public override fun onWindowFocusChanged(hasWindowFocus: Boolean): Unit {
        super.onWindowFocusChanged(hasWindowFocus)
        audioWindowFocus?.invoke(hasWindowFocus)
    }
}

private fun AudioStatus.permitsText(command: AudioCommand): Boolean {
    val reception = radio ?: return false
    if (!currentSource || source != AudioSource.FM || frequencyKHz == null ||
        reception.digital != RadioDigital.NONE || reception.multicastCode != 0 || !canShowRadioText) return false
    return when (command) {
        AudioCommand.REQUEST_STATION_NAME -> canShowStationNames
        AudioCommand.REQUEST_RADIO_TEXT_A, AudioCommand.REQUEST_RADIO_TEXT_B -> true
        else -> false
    }
}

private fun AudioStatus.confirmedText(command: AudioCommand): String? {
    if (!permitsText(command) || textReceipt?.superseded != false) return null
    val value = when (command) {
        AudioCommand.REQUEST_STATION_NAME -> programService
        AudioCommand.REQUEST_RADIO_TEXT_A -> radioTextA
        AudioCommand.REQUEST_RADIO_TEXT_B -> radioTextB
        else -> null
    } ?: return null
    return cleanFmText(value, if (command == AudioCommand.REQUEST_STATION_NAME) 8 else 64)
}

private fun cleanFmText(text: String, limit: Int): String? = text.takeIf {
    it.length in 1..limit && it.isNotBlank() && it.none { c ->
        c.isISOControl() || c == '\uFFFD' || c.category == CharCategory.FORMAT || c.category == CharCategory.SURROGATE ||
            c == '\u2028' || c == '\u2029'
    }
}?.trim()

private fun List<Reading>.sameFrame(id: String, reading: Reading): String? =
    lastOrNull { it.id == id }?.takeIf {
        it.callbackReceipt === reading.callbackReceipt && it.source == reading.source && it.state == DataState.OK
    }?.value

private fun stepDirection(page: ReviewRoute) = if (page == STEP_FM_DOWN) AudioCommand.TUNE_DOWN else AudioCommand.TUNE_UP
private fun isStep(command: AudioCommand) = command == AudioCommand.TUNE_UP || command == AudioCommand.TUNE_DOWN
internal fun matchedStep(up: Boolean, old: Int?, new: Int?): Boolean =
    old != null && old > 0 && new != null && new > 0 && (if (up) new > old else new < old)

internal val ANALOGUE = setOf(AudioSource.FM, AudioSource.AM, AudioSource.LW)

internal fun frequencyNumber(source: AudioSource?, khz: Int): String =
    if (source == AudioSource.FM) BigDecimal.valueOf(khz.toLong(), 3).stripTrailingZeros().toPlainString() else khz.toString()

internal fun frequency(status: AudioStatus, context: Context): String? =
    status.frequencyKHz?.takeIf { status.source in ANALOGUE }?.let { khz ->
        frequencyNumber(status.source, khz) + " " + context.getString(if (status.source == AudioSource.FM) R.string.trip_mhz else R.string.audio_khz)
    }
