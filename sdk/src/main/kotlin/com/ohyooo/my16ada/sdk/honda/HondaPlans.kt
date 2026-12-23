
package com.ohyooo.my16ada.sdk.honda

import com.ohyooo.my16ada.sdk.vehicle.*

internal fun hondaPlans(): List<VehiclePlan> = listOf(
    VehiclePlan("hmodel", "Honda 车型", "com.mitsubishielectric.ada.appservice.navigation.NavigationApService", "com.honda.displayaudio.system.modelinfo.IModelInfo", listOf(

        VehicleQuery(1, "vehicle.hmodel.1", "目标市场代码", "HondaIntList", null),

        VehicleQuery(2, "vehicle.hmodel.2", "部件编号", "String", null),

        VehicleQuery(3, "vehicle.hmodel.3", "品牌代码", "I", null),

        VehicleQuery(4, "vehicle.hmodel.4", "导航类型", "I", null),

        VehicleQuery(5, "vehicle.hmodel.5", "动力类型", "I", null),

        VehicleQuery(6, "vehicle.hmodel.6", "网络类型数组", "HondaIntList", null),
    ), listOf(
    )),
    VehiclePlan("happ", "Honda 应用层", "com.mitsubishielectric.ada.appservice.navigation.NavigationApService", "com.honda.displayaudio.system.applicationinfo.IApplicationInfoService", listOf(

        VehicleQuery(3, "vehicle.happ.3", "应用层状态", "I", null),
    ), listOf(
        VehicleWatch(1, 2, "vehicle.happ.1", "应用层变化", "com.honda.displayaudio.system.applicationinfo.IApplicationInfoCallBacks", "V", intArrayOf(), mapOf(
            1 to VehicleEvent("onApplicationLayerChanged", "status=I", false),
        )),
    )),
    VehiclePlan("hbcn", "Honda 信标", "com.mitsubishielectric.ada.appservice.navigation.NavigationApService", "com.honda.displayaudio.system.beacon.IBCNControl", listOf(

        VehicleQuery(3, "vehicle.hbcn.3", "信标连接状态", "I", null),
    ), listOf(
        VehicleWatch(1, 2, "vehicle.hbcn.1", "信标消息", "com.honda.displayaudio.system.beacon.IBCNControlCallBack", "Z", intArrayOf(), mapOf(
            1 to VehicleEvent("onDataUpdated", "type=I,bytes=[]B,length=I", false),
        )),
    )),
    VehiclePlan("hdsrc", "Honda DSRC", "com.mitsubishielectric.ada.appservice.navigation.NavigationApService", "com.honda.displayaudio.system.dsrc.IDSRCControl", listOf(

        VehicleQuery(3, "vehicle.hdsrc.3", "DSRC 接口返回码", "I", null),
    ), listOf(
    )),
    VehiclePlan("htbt", "Honda 仪表", "com.mitsubishielectric.ada.appservice.navigation.NavigationApService", "com.honda.displayaudio.system.meter.ITBTInformation", listOf(

        VehicleQuery(3, "vehicle.htbt.3", "TBT 接口标志", "Z", null),
    ), listOf(
    )),
    VehiclePlan("hvr", "Honda 语音状态", "com.mitsubishielectric.ada.appservice.navigation.NavigationApService", "com.honda.displayaudio.system.speech.IVRStatus", listOf(

        VehicleQuery(3, "vehicle.hvr.3", "语音功能标志", "Z", null),

        VehicleQuery(6, "vehicle.hvr.6", "图标状态", "I", null),

        VehicleQuery(8, "vehicle.hvr.8", "空调语音模式", "I", null),

        VehicleQuery(10, "vehicle.hvr.10", "麦克风模式代码", "I", null),

        VehicleQuery(12, "vehicle.hvr.12.prompt", "语音设置提示音", "Z", null),

        VehicleQuery(12, "vehicle.hvr.12.onepush", "语音设置单按操作", "Z", null),
    ), listOf(
        VehicleWatch(1, 2, "vehicle.hvr.1", "语音状态变化", "com.honda.displayaudio.system.speech.IVRStatusCallback", "Z", intArrayOf(), mapOf(
            1 to VehicleEvent("onStatusUpdated", "enabled=Z,icon=I,airConMode=I,micMode=I", false),
        )),
    )),
    VehiclePlan("hnavi", "Honda 导航", "com.mitsubishielectric.ada.appservice.navigation.NavigationApService", "com.honda.displayaudio.system.naviinfo.INaviInfoProvider", listOf(

        VehicleQuery(1, "vehicle.hnavi.1", "导航通知配置", "HondaConfig", null),

        VehicleQuery(2, "vehicle.hnavi.2", "导航位置缓存", "HondaLocation", null),

        VehicleQuery(3, "vehicle.hnavi.3", "导航时区缓存", "HondaZone", null),
    ), listOf(
        VehicleWatch(4, 5, "vehicle.hnavi.4", "导航缓存更新", "com.honda.displayaudio.system.naviinfo.INaviInfoListener", "Z", intArrayOf(), mapOf(
            1 to VehicleEvent("onLocationUpdated", "location=HondaLocation", true),
            2 to VehicleEvent("onTimeZoneUpdated", "zone=HondaZone", true),
        )),
    )),
    VehiclePlan("hfmm", "Honda 路况广播", "com.mitsubishielectric.ada.appservice.navigation.NavigationApService", "com.honda.displayaudio.system.traffic.IFMMControl", listOf(
    ), listOf(
        VehicleWatch(1, 2, "vehicle.hfmm.1", "路况广播", "com.honda.displayaudio.system.traffic.IFMMControlCallback", "Z", intArrayOf(), mapOf(
            1 to VehicleEvent("onDataUpdated", "bytes=[]B,length=I", false),
            2 to VehicleEvent("onStatusUpdated", "frequency=F,status=I", false),
        )),
    )),
    VehiclePlan("htele", "Honda 通信状态", "com.mitsubishielectric.ada.appservice.telematics.TelematicsApService", "com.honda.displayaudio.system.telemainfo.ITelemaInfoService", listOf(

        VehicleQuery(11, "vehicle.htele.11", "配置文件名", "String", null),

        VehicleQuery(13, "vehicle.htele.13", "配置修改时间", "J", null),

        VehicleQuery(15, "vehicle.htele.15", "拨号配置更新时间", "J", null),

        VehicleQuery(17, "vehicle.htele.17", "位置上传状态", "Z", null),

        VehicleQuery(21, "vehicle.htele.21", "位置上传设置代码", "I", null),

        VehicleQuery(23, "vehicle.htele.23", "FCD 上传标志", "Z", null),
    ), listOf(
    )),
)
