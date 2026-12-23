
package com.ohyooo.my16ada.sdk.audio

import com.ohyooo.my16ada.sdk.CatalogEntry
import java.util.Collections


public object AudioCommandPaths {

    public val scopes: Set<String> =
        Collections.singleton("com.mitsubishielectric.ada.appservice.avapservice.IAvApService")

    private const val CPU = "com.mitsubishielectric.ada.framework.cpucomservice.ICpuComService"
    private const val AREA = "com.honda.displayaudio.navi.IRadioAreaPresetInfo"
    private const val AREA_CALLBACK = "com.honda.displayaudio.navi.IRadioAreaPresetInfoCallback"
    private const val NAVIGATION = "com.mitsubishielectric.ada.appservice.navigation.INavigationApService"


    public val referenceScopes: Set<String> =
        Collections.unmodifiableSet(scopes + setOf(AREA, AREA_CALLBACK, NAVIGATION, CPU))



    private fun avFields(event: Int, vararg fields: String) =
        fields.map { "vehicle.cpu.215.callback.$event.$it" }


    private fun presetSummary(id: String) = listOf("$id.result", "$id.AM.n", "$id.FM.n")

    private fun interruptReadings() =
        listOf("hu.av.1.event.5.interruptMute", "hu.av.3.event.5.interruptMute")

    private val coverSettings = Collections.unmodifiableList(
        listOf("database.Av.2.28", "database.Av.2.31", "database.Av.2.78")
    )


    public fun relatedReadings(entry: CatalogEntry): List<String> {
        if (entry.kind != "Binder" || entry.scope !in referenceScopes || entry.readingPrefixes.isNotEmpty())
            return emptyList()

        if (entry.scope in scopes && entry.operation == "QUERY" && entry.accessState == "IMPLEMENTED" &&
            entry.name == "getCidSettingFileVer" && entry.signature == "168 ()Ljava/lang/String;")
            return listOf("hu.unit.33.71")
        if (entry.scope !in scopes) {
            if (entry.accessState != "REVIEWED_BLOCKED") return emptyList()
            return when (entry.scope) {
                CPU -> when (entry.name to entry.signature) {


                    "requestAudioFuncStatus" to "23 ()V" ->
                        listOf("hu.unit.53", "hu.unit.31.5", "hu.unit.31.4", "hu.unit.31.24",
                            "hu.unit.31.12", "hu.unit.31.25", "hu.unit.31.29", "hu.unit.31.30")
                    "notifyAudioInterrupt" to
                        "35 (Lcom/mitsubishielectric/ada/framework/cpucomservice/AudioInterruptData;)V" ->
                        interruptReadings()
                    "requestAudioMode" to "38 ()V" ->
                        avFields(2, "audioModeData.avSource", "audioModeData.sysComType")
                    "requestAudioStatus" to "39 (I)V" -> avFields(3, "audioStatusData.speedVolume",
                        "audioStatusData.multiChannelDecode", "audioStatusData.PowerOnMuteActive",
                        "audioStatusData.KeyMuteActive")
                    "requestRadioDispData" to "40 (I)V" ->
                        avFields(5, "radioDisplayData.current.status", "radioDisplayData.current.source",
                            "radioDisplayData.current.frequencyKhz", "radioDisplayData.current.memory",
                            "radioDisplayData.current.hdSubchannel")
                    "requestRadioTunerReceiveInfo" to "41 ()V" ->
                        avFields(6, "amFmMainDb", "amFmSubDb", "snr", "rdsBer", "tuner", "antennaPowered")

                    "requestRadioCharacterData" to "45 (II)V" ->
                        avFields(7, "radioCharacterData.frequencyRaw", "radioCharacterData.textKind")
                    "requestRadioPresetMemoryData" to "46 (I)V" ->
                        avFields(8, "radioPresetMemoryData.Band", "radioPresetMemoryData.PresetMemoryMode")

                    "notifyRadioFunctionControl" to "48 (IIII)V" ->
                        listOf("hu.av.79.4", "hu.av.79.3", "hu.av.79.1", "hu.av.79.2")
                    "requestStationList" to "49 (I)V" ->
                        avFields(9, "stationListData.entryCount", "stationListData.listCleared")
                    "notifyAudioPowerOnMute" to "51 (I)V" -> avFields(3, "audioStatusData.PowerOnMuteActive")
                    "requestExternalDiskDriveDisplayData" to "52 (II[B)V" ->
                        avFields(10, "disc.source", "disc.positionMs", "disc.track", "disc.mode")
                    "requestDabDisplayData" to "54 (I)V" ->
                        avFields(12, "dab.current.status", "dab.current.dabSignalDb", "dab.current.frequencyKhz")
                    "requestDabListInfo" to "55 (II)V" ->
                        avFields(15, "dabListData.ensemble.entryCount", "dabListData.service.entryCount")
                    "requestDabSetting" to "56 (II)V" ->
                        avFields(12, "dab.current.flag.DAB_LINK_SET", "dab.current.flag.FM_LINK_SET",
                            "dab.current.rangeSetting")
                    "requestDabCharacterData" to "57 (I)V" ->
                        avFields(14, "dabCharacterData.Type", "dabCharacterData.frequencyKhz")
                    "notifyHdRadioFunctionControl" to "58 (III)V" ->
                        listOf("hu.av.79.16", "hu.av.79.14", "hu.av.79.15")
                    "requestRadioArtistExperience" to "60 (II)V" ->
                        avFields(18, "artwork.page", "artwork.total", "artwork.payloadBytes")
                    "requestExternalDtvTunerStatus" to "62 ()V" -> avFields(20, "status")
                    "requestSpeakerConnectInfo" to "64 ()V" ->
                        avFields(23, "speakers.reportedCount", "speakers.positions")
                    "requestSpeakerCheckStatus" to "65 ()V" -> avFields(24, "tone", "state")
                    "notifyEqChangeInfo" to "67 (III)V" -> avFields(45, "usbEq.codec", "usbEq.bitRateKbps")
                    "notifyXmAntennaPowerSetting" to "68 (I)V" -> avFields(25, "power")
                    "requestInterruptCancel" to "69 (I)V" -> avFields(5, "radioDisplayData.current.analogNotice")
                    "requestTunerVersionInfo" to "74 ()V" -> avFields(31, "tuner.software")
                    "requestDabTunerReceiveInfo" to "76 ()V" ->
                        avFields(32, "dabTunerReceiveInfoData.intensitySigned", "dabTunerReceiveInfoData.AudioBER")
                    "requestVstMuteStatus" to "77 ()V" -> avFields(33, "vstMuteEnabled")
                    "requestVstMuteStateChange" to "78 (I)V" -> avFields(33, "vstMuteEnabled")
                    "requestExamXmTunerState" to "84 ()V" -> avFields(38, "status")
                    "requestBackSearchSetting" to "86 (II)V" -> avFields(6, "backSearchSetting")
                    "requestXmTerminalInfo" to "88 ()V" -> avFields(43, "xmDcdcOn", "xmEn", "xmReset", "xmSsMsyson")
                    "requestAudioStateTransferData" to "89 ()V" ->
                        avFields(46, "audioType", "decodeDevInfo", "disc.audioStreamType")
                    "notifyDabAnnouncementControl" to "94 (IIII)V" -> avFields(12, "dab.current.flag.TA_SET")
                    else -> emptyList()
                }
                AREA -> when (entry.name to entry.signature) {
                    "isEnabled" to "3 ()Z" -> listOf("hu.nav.61")
                    "requestRadioAreaPresetInfo" to "4 ()V" -> presetSummary("hu.nav.59.event.1")
                    "getRadioPresetInfo" to "5 ()Lcom/honda/displayaudio/navi/RadioPresetInfo;" ->
                        presetSummary("hu.nav.63")
                    "getRadioVersionInfo" to "6 ()Lcom/honda/displayaudio/navi/RadioVersionInfo;" -> listOf("hu.nav.64")
                    else -> emptyList()
                }
                AREA_CALLBACK -> if (entry.name == "onUpdateRadioAreaPresetInfo" &&
                    entry.signature == "1 (Lcom/honda/displayaudio/navi/RadioPresetInfo;)V")
                    presetSummary("hu.nav.59.event.1") else emptyList()
                NAVIGATION -> if (entry.name == "requestRadioAreaPresetInfo" && entry.signature == "62 ()V")
                    presetSummary("hu.nav.59.event.1") else emptyList()
                else -> emptyList()
            }
        }
        if (entry.accessState == "REVIEWED_EXCLUDED") return when (entry.name to entry.signature) {
            "setLastSource" to "6 (I)Z" -> listOf("hu.av.5")
            "setLastScreenMode" to "8 (I)Z" -> listOf("hu.av.7")

            "setLastPlayParameter" to "10 (ILcom/mitsubishielectric/ada/appservice/avapservice/data/AvPlayParameter;)Z" ->
                listOf("hu.av.9.0.parameter.mBandType", "hu.av.9.0.parameter.mFrequency",
                    "hu.av.9.1.parameter.mBandType", "hu.av.9.1.parameter.mFrequency",
                    "hu.av.9.11.parameter.mBandType", "hu.av.9.11.parameter.mFrequency")
            "setAudioSetting" to "12 (ILcom/mitsubishielectric/ada/appservice/avapservice/data/AudioSetting;)Z" ->
                listOf("hu.av.11.0")
            "start" to "14 (ILcom/mitsubishielectric/ada/appservice/avapservice/data/AvPlayParameter;)Z",
            "startExtInfo" to "15 (ILcom/mitsubishielectric/ada/appservice/avapservice/data/AvPlayParameter;II)Z",
            "startWithoutPlay" to "16 (ILcom/mitsubishielectric/ada/appservice/avapservice/data/AvPlayParameter;)Z",
            "startExtInfoWithoutPlay" to "17 (ILcom/mitsubishielectric/ada/appservice/avapservice/data/AvPlayParameter;II)Z",
            "stop" to "18 (I)Z", "stopExtInfo" to "19 (III)Z", "stopWithoutPause" to "226 (I)Z" ->
                listOf("hu.av.13", "hu.av.76", "hu.av.1.event.2.0", "hu.av.1.event.2.1", "hu.av.1.event.2.2",
                    "hu.av.3.event.2.0", "hu.av.3.event.2.1", "hu.av.3.event.2.2")

            "setSpeedVolumeControl" to "21 (II)Z" ->
                listOf("hu.av.20.0", "database.Av.2.21", "hu.av.1.event.5.speedVolumeLevel",
                    "hu.av.3.event.5.speedVolumeLevel")
            "setLoudness" to "23 (II)Z" -> listOf("hu.av.22.0", "database.Av.2.9")
            "setVolume" to "25 (ILcom/mitsubishielectric/ada/appservice/avapservice/data/VolumeRequest;)Z" ->
                listOf("hu.av.24.0")
            "setMute" to "27 (Z)Z", "setMuteExtInfo" to "28 (ZII)Z" -> listOf("hu.av.26")
            "seek" to "30 (II)Z", "seekExtInfo" to "31 (IIII)Z",
            "tuneExtInfo" to "33 (IIII)Z" ->
                listOf("hu.av.29.0.1", "hu.av.29.0.2", "hu.av.29.1.1", "hu.av.29.1.2")
            "tune" to "32 (II)Z" ->
                listOf("hu.av.29.0.1", "hu.av.29.0.2", "hu.av.29.1.1", "hu.av.29.1.2",
                    "hu.av.29.11.1", "hu.av.29.11.2")
            "pause" to "34 (I)Z", "pauseExtInfo" to "35 (III)Z",
            "resume" to "36 (I)Z", "resumeExtInfo" to "37 (III)Z" ->
                listOf("hu.av.39.2", "hu.av.39.19")
            "setPresetChannelList" to "53 (I)Z", "setPresetChannelListExt" to "141 (II)Z" ->
                listOf("hu.av.29.0.3", "hu.av.29.1.3")
            "updateStationList" to "56 (II)Z" ->
                listOf("hu.av.110.6.size", "hu.av.110.106.size", "hu.av.110.1106.size")


            "scan" to "54 (II)Z", "scanExtInfo" to "55 (IIII)Z" ->
                listOf("hu.av.29.0.0", "hu.av.29.0.1", "hu.av.29.1.0", "hu.av.29.1.1",
                    "hu.av.29.11.0", "hu.av.29.11.1")
            "setRadioSettings" to "58 (III)Z" -> listOf("hu.av.79")
            "setBlendMode" to "95 (II)Z" -> listOf("hu.av.94.0", "hu.av.94.1", "hu.av.94.11")
            "playListControl" to "61 (II)Z", "playListControlExtInfo" to "62 (IIII)Z" ->
                listOf("hu.av.109.15.TrackNo", "hu.av.109.19.TrackNo")
            "setMicMute" to "64 (Z)Z" -> listOf("hu.av.63")
            "setTrickPlay" to "65 (II)Z" -> listOf("hu.av.66")

            "setCoverArtSettings" to "68 (IZ)Z" -> listOf("hu.av.67.2", "hu.av.3.event.19.0", "hu.av.3.event.19.1")
            "setMovingCoverArtSettings" to "70 (IZ)Z" -> coverSettings
            "setPlayData" to "77 (IILjava/util/Map;)Z",
            "setPlayDataExtInfo" to "78 (IILjava/util/Map;II)Z" ->
                listOf("hu.av.29.0.2", "hu.av.29.0.3", "hu.av.29.0.channel", "hu.av.29.0.digital",
                    "hu.av.29.0.hd.programs", "hu.av.29.1.2", "hu.av.29.1.3",
                    "hu.av.110.6.size", "hu.av.110.106.size", "hu.av.109.14.2",
                    "hu.av.109.15.TrackNo")
            "setTransmissionVolume" to "83 (I)Z" -> listOf("hu.av.82")
            "setAudioPowerStatus" to "85 (Z)Z" -> listOf("hu.av.13", "hu.av.1.event.1", "hu.av.3.event.1")
            "setPandora" to "104 (Z)Z" -> listOf("database.Av.2.51")

            "updateAudioList" to "111 (IILjava/util/Map;)Z" ->
                listOf("hu.av.1.event.16.0", "hu.av.1.event.16.1", "hu.av.1.event.16.2", "hu.av.1.event.16.3",
                    "hu.av.3.event.16.0", "hu.av.3.event.16.1", "hu.av.3.event.16.2", "hu.av.3.event.16.3")
            "setVolumeAdjustParameter" to "118 (III)Z",
            "initVolumeAdjustParameter" to "119 (II)I" -> listOf("hu.av.117")
            "setVolumeRange" to "166 (III)Z" -> listOf("hu.av.24.0", "hu.av.164.0")

            "cancelInterrupt" to "136 (I)Z" -> avFields(5, "radioDisplayData.current.analogNotice")
            "setVstMuteSetting" to "148 (Z)Z" -> listOf("hu.av.147")
            "setArrayMicMode" to "177 (I)Z" -> listOf("hu.av.176")


            "notifyDisplayData" to "191 (ILcom/mitsubishielectric/ada/appservice/avapservice/data/DisplayData;Landroid/graphics/Bitmap;)V" ->
                listOf("hu.av.109.45.TotalPlaytime")
            "notifyDisplayStatusData" to "192 (ILcom/mitsubishielectric/ada/appservice/avapservice/data/DisplayData;)V" ->
                listOf("hu.av.109.45.MediaState", "hu.av.109.45.Shuffle", "hu.av.109.45.Repeat",
                    "hu.av.109.45.RepeatOne", "hu.av.109.45.repeatMode")
            "notifyCurrentPlayTime" to "193 (II)V" ->
                listOf("hu.av.109.45.CurrentPlayTime")
            "setLastListMode" to "202 (II)Z" -> listOf("hu.av.203")

            "setAvPlayerDisplay" to "224 (J)V" -> listOf("hu.av.225")

            "setMuteInterrupt" to "234 (Z)I" -> interruptReadings()
            else -> emptyList()
        }
        if (entry.accessState != "REVIEWED_BLOCKED") return emptyList()
        return when (entry.name to entry.signature) {
            "getRadioIntencity" to "51 ()Z" -> listOf("hu.av.1.event.7", "hu.av.3.event.7")


            "getRadioText" to "57 (III)Z" -> listOf("hu.av.1.event.3", "hu.av.1.event.8",
                "hu.av.3.event.3.0", "hu.av.3.event.3.1", "hu.av.3.event.3.2", "hu.av.3.event.3.text",
                "hu.av.3.event.8")


            "getMovingCoverArtSettings" to "69 (I)Z" -> coverSettings


            "initAudioSetting" to "75 ()Z" ->
                listOf("hu.av.79.1", "hu.av.79.2", "hu.av.79.3", "hu.av.79.4",
                    "hu.av.79.14", "hu.av.79.15", "hu.av.79.16")
            "getPandora" to "105 ()Z" -> listOf("database.Av.2.51")
            "requestDtvTunerInfo" to "114 ()Z" -> listOf("hu.av.1.event.14", "hu.av.3.event.14")
            "getXmTunerInfo" to "125 ()Ljava/util/List;" -> listOf("hu.av.137.event.1")

            "getRadioArtwork" to "126 (I)Landroid/graphics/Bitmap;" ->
                listOf("hu.av.29.0.artCount", "hu.av.29.1.artCount", "hu.av.29.11.artCount")
            "getArtWork" to "134 (ILjava/util/Map;)Landroid/graphics/Bitmap;" ->
                listOf("hu.av.109.40.artwork")
            "getDiagRtRadioDetail" to "153 ()Z" -> listOf("hu.av.149.event.4")
            "getDiagRtDabDetail" to "154 ()Z" -> listOf("hu.av.149.event.5")

            "getXmTunerStatus" to "173 ()Z" -> avFields(38, "status")
            "getErrorInfo" to "183 ()Lcom/mitsubishielectric/ada/appservice/avapservice/data/ErrorInfo;" ->
                listOf("hu.av.181.event.1")
            else -> emptyList()
        }
    }


    public fun disabledReason(entry: CatalogEntry): String? {
        if (entry.scope !in scopes || entry.accessState != "REVIEWED_EXCLUDED") return null
        val reason = when (entry.name) {
            "start", "startExtInfo", "startWithoutPlay", "startExtInfoWithoutPlay" ->
                "切换音源（FM、AM、蓝牙、CD、AUX）可能延迟执行，请在车机选择音源"
            "seek", "seekExtInfo" -> "FM / AM 自动搜台可能延迟重试"
            "pause", "pauseExtInfo", "resume", "resumeExtInfo" ->
                "蓝牙或 USB 播放控制可能在重连后执行或停止播放"
            "setVolume" -> "音量请求可能重试并覆盖后续调整"
            "playListControl", "playListControlExtInfo" -> "CD 切歌可能启动已暂停的播放，蓝牙切歌可能延迟执行"
            "setTrickPlay" -> "CD 播放模式和启动播放共用命令，切换模式可能意外复播"
            "setPlayData", "setPlayDataExtInfo" -> "列表选台、节目或指定曲目可能在停止后重新启动播放"
            else -> return null
        }

        return reason.takeIf { relatedReadings(entry).isNotEmpty() }
    }

    public fun forEntry(entry: CatalogEntry): List<AudioCommand> {
        if (entry.kind != "Binder" || entry.scope !in scopes) return emptyList()
        return when (entry.name to entry.signature) {
            "tune" to "32 (II)Z" -> listOf(AudioCommand.TUNE_DOWN, AudioCommand.TUNE_UP)
            "getRadioIntencity" to "51 ()Z" -> listOf(AudioCommand.REQUEST_SIGNAL)
            "getRadioText" to "57 (III)Z" -> listOf(AudioCommand.REQUEST_STATION_NAME,
                AudioCommand.REQUEST_RADIO_TEXT_A, AudioCommand.REQUEST_RADIO_TEXT_B)
            else -> emptyList()
        }
    }
}
