
package com.ohyooo.my16ada.sdk.headunit


internal fun rootExtraEndpoints(): List<Endpoint> = listOf(
    Endpoint("road", "ETC 与路侧信标", "com.mitsubishielectric.ada.appservice.roadtovehicle.IRoadToVehicleApService", "com.mitsubishielectric.ada.appservice.roadtovehicle", "com.mitsubishielectric.ada.appservice.roadtovehicle.RoadToVehicleApService", "", listOf(
        Query(1, "getEtcStatus", "ETC 状态", Format.EXTRA, emptyMap()),
        Query(2, "getEtcCardInsertState", "ETC 卡插入状态", Format.EXTRA, emptyMap()),
        Query(3, "getEtcPeriodInfo", "ETC 有效期原值", Format.EXTRA, emptyMap()),
        Query(4, "getEtcHistoryList", "ETC 使用历史", Format.EXTRA, emptyMap()),
        Query(5, "getEtcUserInfo", "ETC 单元信息", Format.EXTRA, emptyMap()),
        Query(6, "getEtcErrorList", "ETC 错误历史", Format.EXTRA, emptyMap()),
        Query(8, "getEtcConnectionDiagInfo", "ETC 连接诊断缓存", Format.EXTRA, emptyMap()),
        Query(10, "getEtcGuidanceSetting", "ETC 引导设置", Format.EXTRA, emptyMap()),
        Query(11, "getEtcConnectionState", "ETC 连接状态", Format.EXTRA, emptyMap()),
        Query(14, "getDsssSettingMenuInfo", "DSSS 菜单设置", Format.EXTRA, emptyMap()),
        Query(17, "getDsssParameters", "DSSS 参数", Format.EXTRA, emptyMap()),
        Query(19, "getDsssHistoryInfo", "DSSS 历史", Format.EXTRA, emptyMap()),
        Query(21, "getBeaconReceiptTimeInfo", "信标接收时间原值", Format.EXTRA, emptyMap()),
        Query(26, "getBeaconConnectionState", "信标连接状态", Format.EXTRA, emptyMap()),
    ), listOf(
        Watch(27, 28, "com.mitsubishielectric.ada.appservice.roadtovehicle.IIBCNControlListener", Ack.TRUE, listOf(
            Event(1, "onDataUpdated", "onDataUpdated", "EXTRA", true),
        ), emptySet()),
        Watch(22, 23, "com.mitsubishielectric.ada.appservice.roadtovehicle.IRoadToVehicleListener", Ack.TRUE, listOf(
            Event(1, "onEtcGuidanceInfoEvent", "onEtcGuidanceInfoEvent", "EXTRA", true),
            Event(2, "onEtcStatusEvent", "onEtcStatusEvent", "EXTRA", true),
            Event(3, "onEtcUsageCharge", "onEtcUsageCharge", "EXTRA", true),
            Event(4, "onEtcCheckResult", "onEtcCheckResult", "EXTRA", true),
            Event(5, "onEtcPeriodInfo", "onEtcPeriodInfo", "EXTRA", true),
            Event(6, "onEtcReceiverConnectStateChange", "onEtcReceiverConnectStateChange", "EXTRA", true),
            Event(7, "onBeaconCollisionPreventionInfoEvent", "onBeaconCollisionPreventionInfoEvent", "EXTRA", true),
            Event(8, "onBeaconSignalOversightPreventionInfoEvent", "onBeaconSignalOversightPreventionInfoEvent", "EXTRA", true),
            Event(9, "onBeaconStopOversightPreventionInfoEvent", "onBeaconStopOversightPreventionInfoEvent", "EXTRA", true),
            Event(10, "onBeaconCrossingCollisionPreventionInfoEvent", "onBeaconCrossingCollisionPreventionInfoEvent", "EXTRA", true),
            Event(11, "onBeaconConnectionDiagInfo", "onBeaconConnectionDiagInfo", "EXTRA", true),
            Event(12, "onDsssParametersSetComplete", "onDsssParametersSetComplete", "EXTRA", true),
            Event(13, "onBeaconReceiverConnectStateChange", "onBeaconReceiverConnectStateChange", "EXTRA", true),
            Event(14, "onBeaconCheckResult", "onBeaconCheckResult", "EXTRA", true),
        ), emptySet()),
    )),
)
