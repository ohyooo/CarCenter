package com.ohyooo.my16ada.preview

import android.content.Context
import com.ohyooo.my16ada.R
import com.ohyooo.my16ada.preview.ReviewRoute.*
import com.ohyooo.my16ada.sdk.CatalogAudioFacts
import com.ohyooo.my16ada.sdk.ContextAudioRead
import com.ohyooo.my16ada.sdk.audio.AudioPlayback
import com.ohyooo.my16ada.sdk.audio.AudioSource
import com.ohyooo.my16ada.sdk.audio.AudioStatus
import com.ohyooo.my16ada.sdk.audio.SoundSettings

internal fun sourceLabel(source: AudioSource?): String = when (source) {
    AudioSource.BLUETOOTH -> "蓝牙音频"
    AudioSource.CD -> "音频 CD"
    AudioSource.DISC_DATA -> "数据光盘"
    AudioSource.OTHER -> "其他音源"
    null -> "音源未确认"
    else -> source.name
}


internal fun audioDetails(
    context: Context, route: ReviewRoute, audio: AudioStatus?, facts: CatalogAudioFacts?, list: ContextAudioRead?,
): CharSequence = buildString {
    val dash = context.getString(R.string.trip_dash)
    fun field(label: String, value: Any?) { append(label).append("：").append(value ?: dash).appendLine() }
    fun flag(value: Boolean?) = value?.let { if (it) "报告开启" else "报告关闭" }
    fun presence(value: Boolean?) = value?.let { if (it) "已报告存在" else "未确认存在或为原厂默认" }
    fun playback(value: AudioPlayback?) = when (value) {
        AudioPlayback.PLAYING -> "报告为播放"
        AudioPlayback.INACTIVE -> "报告为非活动"
        AudioPlayback.FAST_FORWARD -> "报告为快进"
        AudioPlayback.REWIND -> "报告为快退"
        null -> null
    }
    fun sound(value: SoundSettings) {
        field("低音／中音／高音", "${value.bass} / ${value.middle} / ${value.treble}")
        field("前后／左右平衡", "${value.fader} / ${value.balance}")
        field("低音炮设置", value.woofer)
        field("多声道设置码", value.multiChannel)
        field("音源弹窗设置", flag(value.sourcePopup))
    }
    field("已确认的音源", audio?.source?.let(::sourceLabel))
    when (route) {
        FM_RADIO -> {
            field("已回读的频率", audio?.let { frequency(it, context) })
            field("预设号", audio?.currentPreset)
            field("RDS/RBDS", audio?.radio?.rds?.system?.name)
            field("立体声指示", audio?.radio?.stereoIndicator?.let { if (it) "报告置位" else "报告未置位" })
            val canName = audio?.canShowStationNames == true && audio.textReceipt?.superseded == false
            val canText = audio?.canShowRadioText == true && audio.textReceipt?.superseded == false
            field("已许可台名", audio?.programService?.takeIf { canName })
            field("节目文字 A", audio?.radioTextA?.takeIf { canText })
            field("节目文字 B", audio?.radioTextB?.takeIf { canText })
            when (list) {
                ContextAudioRead.PRESETS -> {
                    appendLine(context.getString(R.string.audio_cache_only))
                    audio?.presets.orEmpty().forEach { item ->
                        field("预设 ${item.number}", frequencyNumber(audio?.source, item.frequencyKHz) +
                            if (audio?.source == AudioSource.FM) " MHz" else " kHz")
                    }
                    if (audio?.presets.isNullOrEmpty()) appendLine(context.getString(R.string.audio_no_field))
                }
                ContextAudioRead.STATIONS -> {
                    appendLine(context.getString(R.string.audio_cache_only))
                    audio?.stations.orEmpty().forEach { field("电台频率", frequencyNumber(audio?.source, it.frequencyKHz) +
                        if (audio?.source == AudioSource.FM) " MHz" else " kHz") }
                    audio?.lwStationCodes.orEmpty().forEach { field("长波台表原码", it) }
                    audio?.hdStations.orEmpty().forEach { field("HD 台表 ${it.frequencyKHz} kHz", it.multicasts.joinToString()) }
                    if (audio?.stations.isNullOrEmpty() && audio?.lwStationCodes.isNullOrEmpty() && audio?.hdStations.isNullOrEmpty())
                        appendLine(context.getString(R.string.audio_no_field))
                }
                else -> Unit
            }
        }
        DIGITAL_RADIO -> {
            field("HD 指示（不代表锁定）", flag(audio?.radio?.hdEnabled))
            field("HD 当前节目编号", audio?.radio?.hdMulticast)
            field("HD 广播数据指示", audio?.radio?.digital?.name)
            for (item in audio?.hdPrograms.orEmpty()) field("当前频率公告的 HD 节目", item.multicast)
            for (item in audio?.hdStations.orEmpty()) field("缓存 HD 电台 ${item.frequencyKHz} kHz", item.multicasts.joinToString())
            field("DAB 频道", audio?.dab?.channelId)
            field("DAB 频率", audio?.dab?.frequencyKHz?.let { "$it kHz" })
            field("DAB 信号等级码（非 dBm）", audio?.dab?.signalLevel)
            audio?.dab?.service?.let { field("DAB 集合／服务／组件", "${it.ensembleId} / ${it.serviceId} / ${it.componentId}") }
            val namesAllowed = audio?.canShowStationNames == true
            for (item in audio?.dabPrograms.orEmpty()) {
                val id = item.service
                field("DAB 节目缓存 ${id.ensembleId}/${id.serviceId}/${id.componentId}", item.name?.takeIf { namesAllowed })
            }
            field("DAB 硬件", presence(facts?.hardware?.dab))
            if (audio?.source == AudioSource.SXM) appendLine("仅确认音源，不把其他广播资料当作 SXM 节目。")
        }
        MEDIA_AUDIO -> {
            if (audio?.source != AudioSource.USB) {
                field("播放回报（非实际出声）", playback(audio?.playback))
                field("报告曲序", audio?.trackNumber)
                field("同来源报告曲目数", audio?.trackCount)
                field("CD 介质", audio?.cdMedium?.name)
                field("CD 模式", audio?.cdMode?.name)
                field("CD 位置事件", audio?.cdPositionEventMs?.let { "$it ms（独立事件）" })
                field("CD 曲目缓存", audio?.cdTracks?.takeIf { it.isNotEmpty() }?.joinToString { it.number.toString() })
                audio?.dataDisc?.let {
                    field("数据盘显示序号", it.displayedTrack)
                    field("数据盘文件／文件夹数", "${it.fileCount ?: dash} / ${it.folderCount ?: dash}")
                    field("数据盘模式", it.mode.name)
                    field("数据盘播放回报", it.transport?.name)
                }
                audio?.ipod?.let {
                    field("iPod 已报时长", it.durationMs?.let { n -> "$n ms" })
                    field("iPod 位置事件", it.positionEventMs?.let { n -> "$n ms（独立事件）" })
                    field("iPod 封面缓存标记（非图片）", flag(it.cachedArtworkPresent))
                    field("iPod 重复／随机设置", "${it.repeat?.name ?: dash} / ${it.shuffle?.name ?: dash}")
                }
            }
            field("蓝牙分组浏览回报（不是授权）", presence(facts?.bluetooth?.groupNavigationReported))
            field("蓝牙曲目浏览回报（不是授权）", presence(facts?.bluetooth?.browsingReported))
            field("AUX 连接", presence(audio?.auxConnected ?: facts?.hardware?.aux))
            field("盘片报告", facts?.disc?.let { it.state.name + if (it.fromEvent) " · 事件" else " · 缓存" })
            appendLine(context.getString(R.string.audio_usb_paused))
        }
        AUDIO_SETTINGS -> {
            field(context.getString(R.string.audio_read_power), facts?.power?.let {
                if (it.fromEvent) flag(it.enabled) else if (it.enabled) "开启（原厂缓存）" else "关闭或默认（原厂缓存）"
            })
            field(context.getString(R.string.audio_read_volume), audio?.let { "${it.volume ?: dash} / ${it.volumeMax ?: dash}" })
            field(context.getString(R.string.audio_read_mute), flag(audio?.muted))
            appendLine(context.getString(R.string.audio_read_cache))
            facts?.settings?.let(::sound) ?: appendLine(context.getString(R.string.audio_no_field))
            field("随速音量缓存", facts?.speedVolume?.name)
            field("响度设置码（非 dB）", facts?.loudnessCode)
            field("功放配置", facts?.hardware?.amplifierKind?.name)
            field("功放硬件", presence(facts?.hardware?.amplifier))
            field("中央扬声器", presence(facts?.hardware?.centerSpeaker))
            field("低音炮硬件", presence(facts?.hardware?.subwoofer))
            facts?.changes?.let {
                appendLine(context.getString(R.string.audio_read_event))
                fun time(ms: Long) = "开机后 $ms ms"
                it.keyMute?.let { change -> field("静音变化 · " + time(change.receivedAtElapsedMillis), flag(change.value)) }
                it.speedVolume?.let { change -> field("随速音量变化 · " + time(change.receivedAtElapsedMillis), change.value.name) }
                it.surroundRaw?.let { change -> field("环绕变化原码 · " + time(change.receivedAtElapsedMillis), change.value) }
                it.settings?.let { change ->
                    field("音效变化时刻", time(change.receivedAtElapsedMillis))
                    sound(change.value)
                }
            }
        }
        else -> Unit
    }
}.trimEnd()
