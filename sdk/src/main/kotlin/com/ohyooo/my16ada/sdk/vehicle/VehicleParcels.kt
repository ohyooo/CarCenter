
package com.ohyooo.my16ada.sdk.vehicle

internal val vehicleSchemas = mapOf(
    "DataInfo" to "Data=ByteArray",
    "TimeZoneInfo" to "Id=String,RawOffset=Int",
    "AirConditionerCommandList" to "CommandName=String,CommandData=ByteArray",
    "AirConditionerDisplayData" to "AcStatus=Int,AcMode=Int,FanAirVolume=Int,DrSettingTemperature=Int,AsSettingTemperature=Int,ConnectionStatus=Byte",
    "AirConditionerErrorInfoData" to "AcErrorCount=Int,AcErrorPage=Int,AcErrorHistoryA=ByteArray,AcErrorHistoryB=ByteArray,ConnectionStatus=Byte",
    "AverageFuelEfficiencyAInformation" to "AverageFuelEfficiencyA=Int,AverageFuelEfficiencyAUnit=Byte,TripAOverflowCount=Byte,ConnectionStatus=Byte",
    "AverageFuelEfficiencyInformation" to "AverageFuelEfficiency=Int,PreviousAverageFuelEfficiency=Int,AverageFuelEfficiencyUnit=Byte,FuelCompStatus=Byte,ConnectionStatus=Byte",
    "DistanceToEmptyInformation" to "DistanceToEmpty=Int,DistanceToEmptyUnit=Byte,ConnectionStatus=Byte",
    "EcoDetailScoreInformation" to "EcoMinuteAverageScore=Byte,EcoMinuteAverageScoreUpdate=Byte,EcoAccelScore=Byte,EcoBrakeScore=Byte,EcoIdleScore=Byte,EcoAccelAdviceMessageNumber=Byte,EcoBrakeAdviceMessageNumber=Byte,EcoIdleAdviceMessageNumber=Byte,ConnectionStatus=Byte",
    "EcoInformationPer5minutes" to "Per5minutesList=List",
    "EcoPreviousInformation" to "EcoScore=Int,EcoClass=Byte,EcoAccelScore=Byte,EcoBrakeScore=Byte,EcoIdleScore=Byte,EcoAccelAdviceMessageNumber=Byte,EcoBrakeAdviceMessageNumber=Byte,EcoIdleAdviceMessageNumber=Byte,LoadStatus=Int",
    "EcoTotalScoreInformation" to "EcoScore=Int,EcoClass=Byte,EcoLifeScore=Byte,ConnectionStatus=Byte",
    "EnergyFlowInformation" to "EnergyFlowNumber=Int,HighBattSocRemain=Int,ConnectionStatus=Byte",
    "EvDistanceToEmptyInformation" to "EvDistanceToEmptyMile=Int,EvDistanceToEmptyKm=Int,ConnectionStatus=Byte",
    "FcDistanceToEmptyInformation" to "DistanceToEmptyTotal=Int,ConnectionStatus=Byte",
    "FuelConsumptionInformation" to "FuelConsumption=Int,ConnectionStatus=Byte",
    "HydrogenInformation" to "HydrogenRemain=Int,ConnectionStatus=Byte",
    "InstantFuelEfficiencyInformation" to "InstantFuelEfficiency=Byte,InstantFuelEfficiencyUnit=Byte,FuelMaxValue=Byte,ConnectionStatus=Byte",
    "SolarAngleInformation" to "Reliability=Int,VehicleBearing=Int,Angle=Int,Direction=Int",
    "TripAInformationPackage" to "TripInformation=Parcelable,AverageFuelEfficiencyAInformation=Parcelable",
    "TripInformation" to "TripMeter=Int,TripMeterUnit=Byte,TripA=Int,TripAUnit=Byte,ConnectionStatus=Byte",
    "AntiTheftStatusData" to "Status=Int,Auto=Int,ErrorInfo=Int,ErrorCount=Int,ErrorStatus=Int,RsvVin=Int,IniVin=Int,AddVin=Int,AtInfo=Int",
    "CustomizeSettingData" to "Category=Int,Id=Int,Value=Int,DataType=Int,DataRange=IntArray,FOBKey=BooleanArray,OrderId=Int",
)
