package com.ohyooo.my16ada.preview

import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.session.ReadingUi
import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading
import com.ohyooo.my16ada.sdk.audio.AudioSource
import com.ohyooo.my16ada.sdk.vehicle.TunerDecoder

private const val AV_STATE = "hu.av.state"
internal const val AV_SOURCE = "hu.av.76"

internal fun isAudioSourceEvidence(id: String): Boolean = id == AV_STATE || id == AV_SOURCE

internal fun confirmedAudioSource(rows: Map<String, Reading>): AudioSource? {
    if (rows[AV_STATE]?.audioReadable() == false) return null
    return rows[AV_SOURCE]?.takeIf { it.state == DataState.OK }
        ?.value?.toIntOrNull()?.let { AudioSource.fromCode(it) }
}


internal data class FmPublishedUi(
    val title: Int,
    val status: Int,
    val khz: Int?,
    val cachedAtMillis: Long?,
) {
    companion object {
        private const val AV_RADIO = "hu.av.1.event.3"
        private val fields = setOf(AV_STATE, AV_SOURCE, AV_RADIO, "$AV_RADIO.0", "$AV_RADIO.1", "$AV_RADIO.2")

        fun watches(id: String): Boolean = id in fields

        val Empty = FmPublishedUi(R.string.trip_await_source, R.string.trip_no_read, null, null)

        fun update(previous: ReadingUi, next: ReadingUi, current: FmPublishedUi?): FmPublishedUi {
            if (current != null && previous.epoch == next.epoch &&
                previous.fmSourceSinceElapsedMillis == next.fmSourceSinceElapsedMillis &&
                (previous.rows === next.rows ||
                next.delta?.let { previous.revision == it.fromRevision &&
                    it.ids.none(::watches) } == true)) return current
            return from(next)
        }

        private fun from(frame: ReadingUi): FmPublishedUi {
            val rows = frame.rows
            val endpoint = rows[AV_STATE]
            val selected = rows[AV_SOURCE]
            val report = rows[AV_RADIO]
            val frequency = rows["$AV_RADIO.2"]
            val receipt = frequency?.callbackReceipt
            fun fromFrame(suffix: String): Int? {
                val origin = frequency ?: return null
                return rows["$AV_RADIO.$suffix"]?.takeIf {
                    receipt != null && receipt.hasPayload && it.callbackReceipt === receipt &&
                        it.state == origin.state && it.source == origin.source && it.source.isNotBlank()
                }?.value?.toIntOrNull()
            }
            val retired = report != null && !report.audioReadable() &&
                report.observedAtMillis >= (frequency?.observedAtMillis ?: 0L)
            val blocked = endpoint?.takeUnless(Reading::audioReadable) ?: selected?.takeUnless(Reading::audioReadable)
            val khz = frequency?.takeIf {
                blocked == null && !retired && it.audioReadable() && it.observedAtMillis > 0L && it.unit == "kHz" &&
                    fromFrame("1") == 0 && fromFrame("0") == TunerDecoder.RadioStatus.NORMAL.code
            }?.value?.toIntOrNull()?.takeIf { it > 0 && TunerDecoder.displayableFrequency(0, it) }

            val sourceSince = frame.fmSourceSinceElapsedMillis
            val source = confirmedAudioSource(rows).takeUnless { it == AudioSource.FM && sourceSince == null }
            val otherSource = source != null && source != AudioSource.FM
            val otherRadio = source == AudioSource.AM || source == AudioSource.LW || source == AudioSource.DAB
            val current = khz != null && source == AudioSource.FM && frequency.state == DataState.OK &&
                frequency.hasCallbackProof() && sourceSince != null && receipt != null &&
                receipt.receivedAtElapsedMillis > sourceSince
            val cached = khz != null && !current && !otherRadio
            val title = when {
                otherSource -> R.string.trip_live_other_source
                source == AudioSource.FM -> R.string.trip_fm_frequency
                else -> R.string.trip_await_source
            }
            val status = when {
                blocked != null -> blocked.state.statusWithoutValue()
                current -> R.string.trip_live_fm_report
                otherSource -> R.string.trip_live_other_source
                cached -> if (source == AudioSource.FM) R.string.trip_live_cached else R.string.trip_await_source
                else -> (if (retired) report else frequency)?.state.statusWithoutValue()
            }
            return FmPublishedUi(title, status, khz.takeIf { current || cached },
                frequency?.observedAtMillis.takeIf { cached })
        }

        private fun DataState?.statusWithoutValue(): Int = when (this) {
            DataState.DENIED -> R.string.trip_live_denied
            DataState.INVALID -> R.string.trip_live_invalid
            DataState.ERROR -> R.string.trip_live_error
            DataState.UNSUPPORTED -> R.string.trip_live_unsupported
            DataState.WAITING -> R.string.trip_live_waiting
            else -> R.string.trip_no_read
        }
    }
}

internal fun Reading.audioReadable(): Boolean = state == DataState.OK || state == DataState.CACHED
