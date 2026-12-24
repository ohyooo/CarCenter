
package com.ohyooo.my16ada.sdk.vehicle

internal fun vehicleInfoPlan(queries: List<VehicleQuery> = emptyList(), watches: List<VehicleWatch> = emptyList()): VehiclePlan =
    VehiclePlan("mitsubishi", "车辆", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.VehicleInfoManagerApService",
        "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleInfoManagerApService", queries, watches)

internal fun vehiclePlans(): List<VehiclePlan> = listOf(
    vehicleInfoPlan(listOf(

        VehicleQuery(12, "vehicle.mitsubishi.12.0", "车况 · 照明", "I", 0),

        VehicleQuery(12, "vehicle.mitsubishi.12.1", "车况 · 换挡位置", "I", 1),

        VehicleQuery(12, "vehicle.mitsubishi.12.2", "车况 · 照明取消", "I", 2),

        VehicleQuery(12, "vehicle.mitsubishi.12.3", "车况 · 变速箱类型", "I", 3),

        VehicleQuery(12, "vehicle.mitsubishi.12.4", "车况 · 转向角", "I", 4),

        VehicleQuery(12, "vehicle.mitsubishi.12.5", "车况 · 驻车挡位置", "I", 5),

        VehicleQuery(12, "vehicle.mitsubishi.12.6", "车况 · 驻车制动", "I", 6),

        VehicleQuery(12, "vehicle.mitsubishi.12.8", "车况 · 车速", "I", 8),

        VehicleQuery(12, "vehicle.mitsubishi.12.9", "车况 · 挡位", "I", 9),

        VehicleQuery(13, "vehicle.mitsubishi.13.0", "驾驶操作限制 · 其他", "I", 0),

        VehicleQuery(13, "vehicle.mitsubishi.13.1", "驾驶操作限制 · 邮件", "I", 1),

        VehicleQuery(13, "vehicle.mitsubishi.13.2", "驾驶操作限制 · 影片", "I", 2),

        VehicleQuery(13, "vehicle.mitsubishi.13.3", "驾驶操作限制 · 相机", "I", 3),

        VehicleQuery(13, "vehicle.mitsubishi.13.4", "驾驶操作限制 · 地图", "I", 4),

        VehicleQuery(13, "vehicle.mitsubishi.13.5", "驾驶操作限制 · 音频列表", "I", 5),

        VehicleQuery(13, "vehicle.mitsubishi.13.6", "驾驶操作限制 · 操作限制", "I", 6),

        VehicleQuery(13, "vehicle.mitsubishi.13.7", "驾驶操作限制 · 查看限制", "I", 7),

        VehicleQuery(13, "vehicle.mitsubishi.13.8", "驾驶操作限制 · 配对", "I", 8),

        VehicleQuery(13, "vehicle.mitsubishi.13.9", "驾驶操作限制 · 手机操作", "I", 9),

        VehicleQuery(13, "vehicle.mitsubishi.13.10", "驾驶操作限制 · 手机查看", "I", 10),

        VehicleQuery(13, "vehicle.mitsubishi.13.11", "驾驶操作限制 · 导航操作", "I", 11),

        VehicleQuery(13, "vehicle.mitsubishi.13.12", "驾驶操作限制 · 导航查看", "I", 12),

        VehicleQuery(42, "vehicle.mitsubishi.42", "车速来源选择", "Z", null),

        VehicleQuery(49, "vehicle.mitsubishi.49", "变速箱类型", "I", null),

        VehicleQuery(54, "vehicle.mitsubishi.54", "泊车雷达历史", "Z", null),

        VehicleQuery(94, "vehicle.mitsubishi.94", "输入历史", "[]Z", null),

        VehicleQuery(102, "vehicle.mitsubishi.102", "脚刹", "I", null),

        VehicleQuery(103, "vehicle.mitsubishi.103", "转向灯", "[]I", null),

        VehicleQuery(104, "vehicle.mitsubishi.104", "RDM 状态分支", "Z", null),

        VehicleQuery(105, "vehicle.mitsubishi.105", "发动机预进度", "I", null),
    ), listOf(
        VehicleWatch(1, 2, "vehicle.mitsubishi.1.0", "驾驶限制 · 其他", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleDrivingOperationStatusListener", "I", intArrayOf(0), mapOf(
                1 to VehicleEvent("onNotifyDrivingOperationStatus", "status=I", true),
        )),
        VehicleWatch(1, 2, "vehicle.mitsubishi.1.1", "驾驶限制 · 邮件", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleDrivingOperationStatusListener", "I", intArrayOf(1), mapOf(
                1 to VehicleEvent("onNotifyDrivingOperationStatus", "status=I", true),
        )),
        VehicleWatch(1, 2, "vehicle.mitsubishi.1.2", "驾驶限制 · 影片", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleDrivingOperationStatusListener", "I", intArrayOf(2), mapOf(
                1 to VehicleEvent("onNotifyDrivingOperationStatus", "status=I", true),
        )),
        VehicleWatch(1, 2, "vehicle.mitsubishi.1.3", "驾驶限制 · 相机", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleDrivingOperationStatusListener", "I", intArrayOf(3), mapOf(
                1 to VehicleEvent("onNotifyDrivingOperationStatus", "status=I", true),
        )),
        VehicleWatch(1, 2, "vehicle.mitsubishi.1.4", "驾驶限制 · 地图", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleDrivingOperationStatusListener", "I", intArrayOf(4), mapOf(
                1 to VehicleEvent("onNotifyDrivingOperationStatus", "status=I", true),
        )),
        VehicleWatch(1, 2, "vehicle.mitsubishi.1.5", "驾驶限制 · 音频列表", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleDrivingOperationStatusListener", "I", intArrayOf(5), mapOf(
                1 to VehicleEvent("onNotifyDrivingOperationStatus", "status=I", true),
        )),
        VehicleWatch(1, 2, "vehicle.mitsubishi.1.6", "驾驶限制 · 操作限制", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleDrivingOperationStatusListener", "I", intArrayOf(6), mapOf(
                1 to VehicleEvent("onNotifyDrivingOperationStatus", "status=I", true),
        )),
        VehicleWatch(1, 2, "vehicle.mitsubishi.1.7", "驾驶限制 · 查看限制", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleDrivingOperationStatusListener", "I", intArrayOf(7), mapOf(
                1 to VehicleEvent("onNotifyDrivingOperationStatus", "status=I", true),
        )),
        VehicleWatch(1, 2, "vehicle.mitsubishi.1.8", "驾驶限制 · 配对", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleDrivingOperationStatusListener", "I", intArrayOf(8), mapOf(
                1 to VehicleEvent("onNotifyDrivingOperationStatus", "status=I", true),
        )),
        VehicleWatch(1, 2, "vehicle.mitsubishi.1.9", "驾驶限制 · 手机操作", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleDrivingOperationStatusListener", "I", intArrayOf(9), mapOf(
                1 to VehicleEvent("onNotifyDrivingOperationStatus", "status=I", true),
        )),
        VehicleWatch(1, 2, "vehicle.mitsubishi.1.10", "驾驶限制 · 手机查看", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleDrivingOperationStatusListener", "I", intArrayOf(10), mapOf(
                1 to VehicleEvent("onNotifyDrivingOperationStatus", "status=I", true),
        )),
        VehicleWatch(1, 2, "vehicle.mitsubishi.1.11", "驾驶限制 · 导航操作", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleDrivingOperationStatusListener", "I", intArrayOf(11), mapOf(
                1 to VehicleEvent("onNotifyDrivingOperationStatus", "status=I", true),
        )),
        VehicleWatch(1, 2, "vehicle.mitsubishi.1.12", "驾驶限制 · 导航查看", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleDrivingOperationStatusListener", "I", intArrayOf(12), mapOf(
                1 to VehicleEvent("onNotifyDrivingOperationStatus", "status=I", true),
        )),
        VehicleWatch(3, 4, "vehicle.mitsubishi.3", "换挡位置", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleShiftPositionListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyShiftPosition", "status=I", true),
        )),
        VehicleWatch(5, 6, "vehicle.mitsubishi.5", "驻车挡", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleShiftParkPositionListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyShiftParkPosition", "status=I", true),
        )),
        VehicleWatch(9, 10, "vehicle.mitsubishi.9", "转向角", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleSteeringAngleListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onSteeringAngle", "angle=D", true),
                2 to VehicleEvent("onSteeringAngleError", "error=I", true),
        )),
        VehicleWatch(14, 15, "vehicle.mitsubishi.14", "点火状态", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleIgnitionStatusListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyIgnitionStatus", "status=I", true),
        )),
        VehicleWatch(27, 28, "vehicle.mitsubishi.27", "迎宾状态", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleWelcomeStateListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyWelcomeState", "status=I", true),
        )),
        VehicleWatch(29, 30, "vehicle.mitsubishi.29", "IG信息", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleIGInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyIGStatus", "status=I", true),
        )),
        VehicleWatch(33, 34, "vehicle.mitsubishi.33", "防盗有效性", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleAntiTheftValidateListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyAntiTheftValidate", "status=I", true),
        )),
        VehicleWatch(37, 38, "vehicle.mitsubishi.37", "MICU车身模块", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleMicuBcmInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyMicuBcmInformation", "status=[]I", true),
        )),
        VehicleWatch(39, 40, "vehicle.mitsubishi.39", "驻车信息", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleParkingInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyParkingInformation", "tvparking=I,naviparking=I", true),
        )),
        VehicleWatch(43, 44, "vehicle.mitsubishi.43.6.6", "车速阈值 6/6", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehiclePassThresholdSpeedInformationListener", "I", intArrayOf(6, 6), mapOf(
                1 to VehicleEvent("onNotifyPassThresholdSpeedInformation", "status=I", true),
        )),
        VehicleWatch(47, 48, "vehicle.mitsubishi.47", "HDS连接", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleHDSConnectInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyHDSConnectStatus", "connection=I", true),
        )),
        VehicleWatch(50, 51, "vehicle.mitsubishi.50", "FOB钥匙编号", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleFOBKeyNumberInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyFOBKeyNumber", "fob=I", true),
        )),
        VehicleWatch(52, 53, "vehicle.mitsubishi.52", "泊车雷达", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleParkSensInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyParkSensInformation", "signalInfo=Bundle", true),
        )),
        VehicleWatch(56, 57, "vehicle.mitsubishi.56", "车速脉冲", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleVspPulseInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyVspPulse", "status=I", true),
        )),
        VehicleWatch(58, 59, "vehicle.mitsubishi.58", "VIN分段", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleVinNoInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyVinNo", "signalInfo=Bundle", true),
        )),
        VehicleWatch(60, 61, "vehicle.mitsubishi.60", "相机CAN", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleCanInformationForCameraApServiceListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyLaneWatchTurnSw", "turnLeft=I,turnRight=I", true),
                2 to VehicleEvent("onNotifyCustomizeCamera", "backLight=I,winkerLeft=I,winkerRight=I", true),
        )),
        VehicleWatch(63, 64, "vehicle.mitsubishi.63", "防盗状态", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleAntiTheftInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyAntiTheftStatus", "antiTheftStatusData=AntiTheftStatusData", true),
        )),
        VehicleWatch(65, 66, "vehicle.mitsubishi.65", "VIN缓存", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleVinCodeInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyVinCode", "vinBcanLength=I,vinBcan=[]B,vinInitialMemoryLength=I,vinInitialMemory=[]B,vinAddMemoryLength=I,vinAddMemory=[]B", true),
        )),
        VehicleWatch(68, 69, "vehicle.mitsubishi.68", "AT序列号", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleAtSerialCodeInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyAtSerialCode", "atCodeLength=I,atCode=[]B,serialCodeLength=I,serialCode=[]B", true),
        )),
        VehicleWatch(72, 73, "vehicle.mitsubishi.72", "备份清除结果", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleBackupClearInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyBackupInfoClearResult", "cpuId=I,result=I", true),
        )),
        VehicleWatch(75, 76, "vehicle.mitsubishi.75", "B-CAN驻车制动", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleBcanParkingBrakeListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyBcanParkingBrake", "status=I", true),
        )),
        VehicleWatch(77, 78, "vehicle.mitsubishi.77", "车辆定制结果", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleVehicleCustomizeInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyCustomizeResult", "type=I,result=I", true),
                2 to VehicleEvent("onNotifyCustomizeCategory", "category=[]I", true),
                3 to VehicleEvent("onNotifyCustomizeSettingValue", "data=List", true),
        )),
        VehicleWatch(89, 90, "vehicle.mitsubishi.89", "仪表灯", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleMeterIllStatusInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyMeterIllStatus", "status=I", true),
        )),
        VehicleWatch(91, 92, "vehicle.mitsubishi.91", "IG电压", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleIGVoltageInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyIGVoltage", "voltage=I", true),
        )),
        VehicleWatch(96, 97, "vehicle.mitsubishi.96", "泊车雷达2", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleParkSens2InformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyParkSens2Information", "signalInfo=Bundle", true),
        )),
        VehicleWatch(98, 99, "vehicle.mitsubishi.98", "电压与车速脉冲", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleBatteryAndVspPulseInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyBatteryAndVspPulseInformation", "pulse=J,voltage=I", true),
        )),
        VehicleWatch(100, 101, "vehicle.mitsubishi.100", "挡位", "com.mitsubishielectric.ada.appservice.vehicleinfomanager.IVehicleGearInformationListener", "I", intArrayOf(), mapOf(
                1 to VehicleEvent("onNotifyGearInformation", "gear=I", true),
        )),
    )),
    VehiclePlan("air", "空调", "com.mitsubishielectric.ada.appservice.vehiclecoordination.VehicleCoordinationService", "com.mitsubishielectric.ada.appservice.vehiclecoordination.IAirConditionerManager", listOf(

        VehicleQuery(3, "vehicle.air.3", "空调连接状态", "Z", null),

        VehicleQuery(4, "vehicle.air.4", "太阳角计算结果", "SolarAngleInformation", null),

        VehicleQuery(7, "vehicle.air.7", "太阳角模式", "I", null),

        VehicleQuery(9, "vehicle.air.9", "日照调试参数", "SolarAngleInformation", null),

        VehicleQuery(12, "vehicle.air.12", "方向盘位置", "I", null),

        VehicleQuery(19, "vehicle.air.19", "可用空调命令名称", "[]AirConditionerCommandList", null),

        VehicleQuery(34, "vehicle.air.34.0", "空调设定状态 · 气候控制", "I", 0),

        VehicleQuery(34, "vehicle.air.34.1", "空调设定状态 · 空调开关", "I", 1),

        VehicleQuery(34, "vehicle.air.34.2", "空调设定状态 · 前除霜", "I", 2),

        VehicleQuery(35, "vehicle.air.35.1", "车机协调设置 · 方向盘备份", "I", 1),

        VehicleQuery(35, "vehicle.air.35.2", "车机协调设置 · 车型备份", "I", 2),

        VehicleQuery(35, "vehicle.air.35.3", "车机协调设置 · 临时方向盘位置", "I", 3),

        VehicleQuery(37, "vehicle.air.37", "启用临时方向盘位置", "I", null),
    ), listOf(
        VehicleWatch(1, 2, "vehicle.air.1", "太阳角", "com.mitsubishielectric.ada.appservice.vehiclecoordination.ISolarAngleCallback", "Z", intArrayOf(), mapOf(
                1 to VehicleEvent("updateSolarAngle", "parameter=SolarAngleInformation", true),
        )),
        VehicleWatch(14, 15, "vehicle.air.14", "B-CAN信号", "com.mitsubishielectric.ada.appservice.vehiclecoordination.IVehicleCoordinationBcanStateCallback", "Z", intArrayOf(), mapOf(
                1 to VehicleEvent("notifyBcanStatus", "type=I,signalInfo=Bundle,result=I", true),
        )),
        VehicleWatch(16, 17, "vehicle.air.16", "F-CAN信号", "com.mitsubishielectric.ada.appservice.vehiclecoordination.IVehicleCoordinationFcanStateCallback", "Z", intArrayOf(), mapOf(
                1 to VehicleEvent("notifyFcanStatus", "type=I,signalInfo=Bundle,result=I", true),
        )),
        VehicleWatch(21, 22, "vehicle.air.21", "空调显示", "com.mitsubishielectric.ada.appservice.vehiclecoordination.IAirConditionerDisplayDataCallback", "Z", intArrayOf(), mapOf(
                1 to VehicleEvent("notifyAcDisplayData", "acState=AirConditionerDisplayData", true),
        )),
        VehicleWatch(23, 24, "vehicle.air.23", "空调状态", "com.mitsubishielectric.ada.appservice.vehiclecoordination.IAirConditionerStatusCallback", "Z", intArrayOf(), mapOf(
                1 to VehicleEvent("notifyAcStatus", "acState=I,bcanStatus=Z", true),
        )),
        VehicleWatch(25, 26, "vehicle.air.25", "空调错误", "com.mitsubishielectric.ada.appservice.vehiclecoordination.IAirConditionerErrorInfoCallback", "Z", intArrayOf(), mapOf(
                1 to VehicleEvent("notifyErrorInformation", "error=AirConditionerErrorInfoData", true),
        )),
        VehicleWatch(27, 28, "vehicle.air.27", "空调传感器", "com.mitsubishielectric.ada.appservice.vehiclecoordination.IAirConditionerSensorDataCallback", "Z", intArrayOf(), mapOf(
                1 to VehicleEvent("notifySensorValue", "id=I,value=I,bcanStatus=Z", true),
        )),
        VehicleWatch(29, 30, "vehicle.air.29", "温度偏移", "com.mitsubishielectric.ada.appservice.vehiclecoordination.IAirConditionerUserCustomCallback", "Z", intArrayOf(), mapOf(
                1 to VehicleEvent("notifyTemperatureShift", "temperatureShift=I,bcanStatus=Z", true),
        )),
        VehicleWatch(32, 33, "vehicle.air.32", "气候控制", "com.mitsubishielectric.ada.appservice.vehiclecoordination.IAirConditionerClimateCallback", "Z", intArrayOf(), mapOf(
                1 to VehicleEvent("notifyClimateStatus", "climate=I,bcanStatus=Z,displayMode=I", true),
        )),
    )),
    VehiclePlan("eco", "能耗与里程", "com.mitsubishielectric.ada.appservice.vehiclecoordination.VehicleCoordinationService", "com.mitsubishielectric.ada.appservice.vehiclecoordination.IEcoAndTripInformationManager", listOf(

        VehicleQuery(1, "vehicle.eco.1", "瞬时能效", "InstantFuelEfficiencyInformation", null),

        VehicleQuery(2, "vehicle.eco.2", "平均能效", "AverageFuelEfficiencyInformation", null),

        VehicleQuery(3, "vehicle.eco.3", "Trip A 与平均能效", "TripAInformationPackage", null),

        VehicleQuery(4, "vehicle.eco.4", "剩余续航", "DistanceToEmptyInformation", null),

        VehicleQuery(5, "vehicle.eco.5", "Trip A 历史", "[]TripAInformationPackage", null),

        VehicleQuery(7, "vehicle.eco.7", "节能总分", "EcoTotalScoreInformation", null),

        VehicleQuery(8, "vehicle.eco.8", "节能得分明细", "EcoDetailScoreInformation", null),

        VehicleQuery(9, "vehicle.eco.9", "燃料消耗", "FuelConsumptionInformation", null),

        VehicleQuery(10, "vehicle.eco.10", "上次节能总分", "EcoTotalScoreInformation", null),

        VehicleQuery(11, "vehicle.eco.11", "上次节能得分明细", "EcoDetailScoreInformation", null),

        VehicleQuery(12, "vehicle.eco.12", "每五分钟能耗记录", "EcoInformationPer5minutes", null),

        VehicleQuery(13, "vehicle.eco.13", "节能与里程日志", "String", null),

        VehicleQuery(17, "vehicle.eco.17", "燃料电池续航", "FcDistanceToEmptyInformation", null),

        VehicleQuery(18, "vehicle.eco.18", "纯电续航", "EvDistanceToEmptyInformation", null),

        VehicleQuery(19, "vehicle.eco.19", "Trip A 平均能效", "AverageFuelEfficiencyAInformation", null),

        VehicleQuery(20, "vehicle.eco.20", "能量流", "EnergyFlowInformation", null),

        VehicleQuery(21, "vehicle.eco.21", "氢气余量", "HydrogenInformation", null),

        VehicleQuery(22, "vehicle.eco.22", "行车电脑页签", "I", null),

        VehicleQuery(24, "vehicle.eco.24", "上次节能信息", "EcoPreviousInformation", null),
    ), listOf(
        VehicleWatch(15, 16, "vehicle.eco.15", "能耗信号", "com.mitsubishielectric.ada.appservice.vehiclecoordination.IFuelConsumptionCanDataCallback", "Z", intArrayOf(), mapOf(
                1 to VehicleEvent("updateTricon3", "data=[]I,canStatus=Z", true),
                2 to VehicleEvent("updateMetPhone1", "data=[]I,canStatus=Z", true),
                3 to VehicleEvent("updateTriconPhew", "data=[]I,canStatus=Z", true),
        )),
    )),
    VehiclePlan("honda", "Honda 车辆", "com.mitsubishielectric.ada.appservice.navigation.NavigationApService", "com.honda.displayaudio.system.vehicleinfo.IVehicleInfoService", listOf(

        VehicleQuery(3, "vehicle.honda.3", "行驶限制", "I", null),

        VehicleQuery(4, "vehicle.honda.4", "停车限制", "I", null),

        VehicleQuery(5, "vehicle.honda.5", "车辆识别码（遮罩）", "String", null),

        VehicleQuery(6, "vehicle.honda.6", "序列号（遮罩）", "String", null),

        VehicleQuery(7, "vehicle.honda.7", "昼夜模式", "I", null),

        VehicleQuery(8, "vehicle.honda.8", "导航数据目录", "String", null),

        VehicleQuery(9, "vehicle.honda.9", "熄屏状态", "I", null),

        VehicleQuery(10, "vehicle.honda.10.1", "USB 存储路径 · USB 1", "String", 1),

        VehicleQuery(10, "vehicle.honda.10.2", "USB 存储路径 · USB 2", "String", 2),

        VehicleQuery(11, "vehicle.honda.11", "陀螺仪校准代码", "B", null),

        VehicleQuery(12, "vehicle.honda.12", "安装角", "I", null),

        VehicleQuery(13, "vehicle.honda.13", "陀螺仪部件角", "I", null),

        VehicleQuery(14, "vehicle.honda.14.0", "系统数据 · 制造商代码", "DataInfo", 0),

        VehicleQuery(14, "vehicle.honda.14.1", "系统数据 · 设备标识（遮罩）", "DataInfo", 1),

        VehicleQuery(14, "vehicle.honda.14.2", "系统数据 · 宽频 FM", "DataInfo", 2),
    ), listOf(
        VehicleWatch(1, 2, "vehicle.honda.1", "自动判断与显示状态", "com.honda.displayaudio.system.vehicleinfo.IVehicleInfoCallBacks", "V", intArrayOf(), mapOf(
                1 to VehicleEvent("onReceiveAutoJudge", "regulation=I", false),
                2 to VehicleEvent("onReceiveAutoJudgePark", "regulation=I", false),
                3 to VehicleEvent("onSensorChanged", "sensor=I,uptimemillis=J,values1=F,values2=F,values3=F,values4=F,values5=F", false),
                4 to VehicleEvent("onReceiveDayNightStatus", "status=I", false),
                5 to VehicleEvent("onReceiveScreenOffStatus", "status=I", false),
        )),
    )),
    VehiclePlan("drive", "Honda 续航", "com.mitsubishielectric.ada.appservice.navigation.NavigationApService", "com.honda.displayaudio.system.driveinfo.IDriveInfoService", listOf(

        VehicleQuery(1, "vehicle.drive.1", "续航单位代码", "I", null),

        VehicleQuery(2, "vehicle.drive.2", "总续航", "I", null),

        VehicleQuery(3, "vehicle.drive.3", "纯电续航", "I", null),

        VehicleQuery(4, "vehicle.drive.4", "燃油续航", "I", null),
    ), listOf(
    )),
    cpuPlan(),
)
