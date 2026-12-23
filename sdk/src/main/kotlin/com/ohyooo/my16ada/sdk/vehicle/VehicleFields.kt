
package com.ohyooo.my16ada.sdk.vehicle


internal class PhoneFrame(val id: Int, val fields: Map<String, String>)

internal val phoneFrames = mapOf(
    1 to PhoneFrame(318264145, mapOf("INCARTEMP" to "车内温度")),
    10 to PhoneFrame(318332752, mapOf(
        "TRIP_A" to "行程 A", "DISPLAY_TRIPB" to "行程 B", "TRIP_A_UNIT" to "行程 A/B 单位"
    )),
    11 to PhoneFrame(318333008, mapOf(
        "INSTANT_FUEL" to "瞬时油耗表格数", "INSTANT_FUEL_UNIT" to "瞬时油耗单位",
        "INSTANT_FUEL_MAX" to "表盘上限", "INSTANT_FUEL_MAX_SEG" to "表盘最大格数"
    )),
    12 to PhoneFrame(318333264, mapOf(
        "AVERAGE_FUEL_A" to "行程 A 平均能效", "TRICOM_AVG_FUELB" to "行程 B 平均能效",
        "AVERAGE_FUEL_UNIT_A" to "行程 A/B 能效单位",
        "TRIP_A_OVER_COUNT" to "行程 A 溢出计数"
    )),
    13 to PhoneFrame(318333520, mapOf("DISTANCE_TO_EMPTY" to "续航", "DISTANCE_TO_EMPTY_UNIT" to "续航单位")),
    14 to PhoneFrame(318335824, mapOf(
        "AVERAGE_FUEL" to "平均油耗", "PRE_AVERAGE_FUEL" to "上次平均油耗",
        "AVERAGE_FUEL_UNIT" to "平均油耗单位", "FUEL_COMP" to "油耗补偿标志"
    )),
    22 to PhoneFrame(251220561, mapOf("ACTEMP_DR" to "驾驶席设定温度", "ACTEMP_AS" to "副驾驶席设定温度")),
    159 to PhoneFrame(3216, mapOf("FUEL_CONSUMPTION" to "燃料消耗"))
)

internal val coordinationFields = mapOf(
    "CAN_DATA_INCARTEMP" to (0..7),
    "CAN_DATA_ACTEMP_DR" to (8..13),
    "CAN_DATA_ACTEMP_AS" to (16..21),
    "CAN_DATA_INSTANT_FUEL" to (34..39),
    "CAN_DATA_INSTANT_FUEL_UNIT" to (32..33),
    "CAN_DATA_INSTANT_FUEL_MAX" to (44..47),
    "CAN_DATA_INSTANT_FUEL_MAX_SEG" to (40..43),
    "CAN_DATA_AVERAGE_FUEL" to (2..12),
    "CAN_DATA_PRE_AVERAGE_FUEL" to (13..23),
    "CAN_DATA_AVERAGE_FUEL_UNIT" to (0..1),
    "CAN_DATA_FUEL_COMP" to (46..46),
    "CAN_DATA_TRIP_A" to (6..22),
    "CAN_DATA_DISPLAY_TRIPB" to (23..39),
    "CAN_DATA_TRIP_A_UNIT" to (0..0),
    "CAN_DATA_AVERAGE_FUEL_A" to (5..15),
    "CAN_DATA_TRICOM_AVG_FUELB" to (21..31),
    "CAN_DATA_AVERAGE_FUEL_UNIT_A" to (0..1),
    "CAN_DATA_TRIP_A_OVER_COUNT" to (48..51),
    "CAN_DATA_DISTANCE_TO_EMPTY" to (5..15),
    "CAN_DATA_DISTANCE_TO_EMPTY_UNIT" to (0..0),
    "CAN_DATA_ECO_LIFE_SCORE" to (1..7),
    "CAN_DATA_ECO_RESENT_DRIVE" to (8..15),
    "CAN_DATA_ECO_SCORE" to (16..23),
    "CAN_DATA_ECO_CLASS" to (29..31),
    "CAN_DATA_ECO_ALIVE_COUNTER_384" to (50..51),
    "CAN_DATA_ECO_CHECKSUM_384" to (52..55),
    "CAN_DATA_ECO_MINUTE_AVERAGE_SCORE" to (1..7),
    "CAN_DATA_ECO_MINUTE_AVERAGE_SCORE_UPDATE" to (0..0),
    "CAN_DATA_ECO_ACCEL_SCORE" to (9..15),
    "CAN_DATA_ECO_BRAKE_SCORE" to (17..23),
    "CAN_DATA_ECO_IDLE_SCORE" to (25..31),
    "CAN_DATA_ECO_ADVICE_MESSAGE_NUM" to (32..32),
    "CAN_DATA_ECO_ACCEL_ADVICE" to (33..36),
    "CAN_DATA_ECO_BRAKE_ADVICE" to (37..40),
    "CAN_DATA_ECO_IDLE_ADVICE" to (41..44),
    "CAN_DATA_ECO_ALIVE_COUNTER_385" to (58..59),
    "CAN_DATA_ECO_CHECKSUM_385" to (60..63),
    "CAN_DATA_ENG_COOLANT_TEMP" to (0..7),
    "CAN_DATA_FUEL_CONSUMPTION" to (16..31),
    "CAN_DATA_FUEL_CONSUMPTION_ALIVE_COUNTER" to (58..59),
    "CAN_DATA_FUEL_CONSUMPTION_CHECKSUM" to (60..63),
    "CAN_DATA_PARKING_BRAKE_ALARM" to (12..12),
    "CAN_DATA_DRIVER_SEAT_BELT_ALARM" to (13..13),
    "CAN_DATA_PASSENGER_SEAT_BELT_ALARM" to (14..14),
    "CAN_DATA_EPB_REQ_INFO_AUTOREL" to (0..0),
    "CAN_DATA_EPB_REQ_INFO_MANREL" to (1..1),
    "CAN_DATA_EPB_REQ_INFO_ALIVE_COUNTER" to (58..59),
    "CAN_DATA_EPB_REQ_INFO_CHECKSUM" to (60..63),
    "CAN_DATA_ACSTATE_FRAC_AC" to (34..35),
    "CAN_DATA_ACSTATE_DRMODE_AC" to (24..26),
    "CAN_DATA_ACSTATE_FRFAN_AC" to (4..7),
    "CAN_DATA_ACSTATE_DRTEMP_AC" to (8..13),
    "CAN_DATA_ACSTATE_ASTEMP_AC" to (16..21),
    "CAN_DATA_ACDIAG_ACSTATUS" to (0..2),
    "CAN_DATA_ACDIAG_ACDIAG_NO" to (24..28),
    "CAN_DATA_ACDIAG_ACDIAG_HEADER" to (4..7),
    "CAN_DATA_ACDIAG_ACDIAG_A_ONE" to (8..8),
    "CAN_DATA_ACDIAG_ACDIAG_A_TWO" to (9..9),
    "CAN_DATA_ACDIAG_ACDIAG_A_THREE" to (10..10),
    "CAN_DATA_ACDIAG_ACDIAG_A_FOUR" to (11..11),
    "CAN_DATA_ACDIAG_ACDIAG_A_FIVE" to (12..12),
    "CAN_DATA_ACDIAG_ACDIAG_A_SIX" to (13..13),
    "CAN_DATA_ACDIAG_ACDIAG_A_SEVEN" to (14..14),
    "CAN_DATA_ACDIAG_ACDIAG_A_EIGHT" to (15..15),
    "CAN_DATA_ACDIAG_ACDIAG_B_ONE" to (16..16),
    "CAN_DATA_ACDIAG_ACDIAG_B_TWO" to (17..17),
    "CAN_DATA_ACDIAG_ACDIAG_B_THREE" to (18..18),
    "CAN_DATA_ACDIAG_ACDIAG_B_FOUR" to (19..19),
    "CAN_DATA_ACDIAG_ACDIAG_B_FIVE" to (20..20),
    "CAN_DATA_ACDIAG_ACDIAG_B_SIX" to (21..21),
    "CAN_DATA_ACDIAG_ACDIAG_B_SEVEN" to (22..22),
    "CAN_DATA_ACDIAG_ACDIAG_B_EIGHT" to (23..23),
    "CAN_DATA_ACDIAG_ACSENS_ID" to (32..36),
    "CAN_DATA_ACDIAG_ACSENS_VALUE" to (40..47),
    "CAN_DATA_ACDIAG_ACTEMPSHIFT" to (30..31),
    "CAN_DATA_ACFB_CLIMATE" to (23..23),
    "CAN_DATA_ACSTATE_ACVARIATION" to (48..49),
    "CAN_DATA_ACSTATE_LHRH_DISP" to (50..50),
    "CAN_DATA_ACFB_ACTEMP_DR" to (0..0),
    "CAN_DATA_ACFB_ACTEMP_AS" to (1..1),
    "CAN_DATA_ACFB_ACFAN_FR" to (8..8),
    "CAN_DATA_ACFB_ACFAN_RR" to (9..9),
    "CAN_DATA_ACSTATE_ACTIVE_AC" to (40..40),
    "CAN_DATA_ACSTATE_LASTINPUT_AC" to (0..2),
    "CAN_DATA_ACSTATE_DISP_AC" to (3..3),
    "CAN_DATA_ACSTATE_DRMAXHOT_AC" to (14..14),
    "CAN_DATA_ACSTATE_DRMAXCOOL_AC" to (15..15),
    "CAN_DATA_ACSTATE_ASMAXHOT_AC" to (22..22),
    "CAN_DATA_ACSTATE_ASMAXCOOL_AC" to (23..23),
    "CAN_DATA_ACSTATE_ASMODE_AC" to (27..29),
    "CAN_DATA_ACSTATE_SYNC_AC" to (30..31),
    "CAN_DATA_ACSTATE_RECFRE_AC" to (32..33),
    "CAN_DATA_ACSTATE_FRFULLAUTO_AC" to (36..36),
    "CAN_DATA_ACSTATE_FRFANAUTO_AC" to (37..37),
    "CAN_DATA_ACSTATE_DRMODEAUTO_AC" to (38..38),
    "CAN_DATA_ACSTATE_ASMODEAUTO_AC" to (39..39),
    "CAN_DATA_ACSTATE_RRDEF_AC" to (41..41),
    "CAN_DATA_ACSTATE_FRDEF_AC" to (42..42),
    "CAN_DATA_ACSTATE_ION_AC" to (43..43),
    "CAN_DATA_ACSTATE_05TEMPSTEP_AC" to (60..60),
    "CAN_DATA_ACSTATE_NORESPONSE_HARDSW_AC" to (61..61),
    "CAN_DATA_ACSTATE_NORESPONSE_PANEL_AC" to (62..62),
    "CAN_DATA_ACSTATE_NORESPONSE_VOICE_AC" to (63..63),
    "CAN_DATA_ENG_OILPURESSUR_LAMP_METER_INT" to (53..53),
    "CAN_DATA_TRICOM_PHEV_RANGE_TOTAL" to (13..23),
    "CAN_DATA_MET_TRICOM_EVRANGE_KM" to (8..15),
    "CAN_DATA_MET_TRICOM_EVRANGE_MILE" to (24..31),
    "CAN_DATA_ACFB_ACTEMP_RR_FB" to (2..2),
    "CAN_DATA_ACFB_ACMODE_DR_FB" to (4..4),
    "CAN_DATA_ACFB_ACMODE_AS_FB" to (5..5),
    "CAN_DATA_ACFB_ACMODE_RR_FB" to (6..6),
    "CAN_DATA_ACFB_ACAUTO_FR_FB" to (12..12),
    "CAN_DATA_ACFB_ACAUTO_RR_FB" to (13..13),
    "CAN_DATA_ACFB_ACAC_FR_FB" to (14..14),
    "CAN_DATA_ACFB_ACAC_RR_FB" to (15..15),
    "CAN_DATA_ACFB_ACSYNC_FB" to (16..16),
    "CAN_DATA_ACFB_ACRECFRS_FB" to (17..17),
    "CAN_DATA_ACFB_ACRRDEF_FB" to (18..18),
    "CAN_DATA_ACFB_ACFRDEF_FB" to (19..19),
    "CAN_DATA_ENG_OPERATION_MODE" to (12..15),
    "CAN_DATA_ENG_DISP_SOC_SEG" to (0..7),
    "CAN_DATA_FC_LAMP_H2SEG_REQ" to (16..23),
)

internal val coordinationKeys = setOf(
    "C_TRICOM1_UNIT",
    "C_TRICOM_INST_FUEL_TARGET_SEG",
    "C_TRICOM_INST_FUEL_MAX_SEG",
    "C_TRICOM_INST_FUEL_MAX_VALUE",
    "C_TRICOM4_UNIT",
    "C_METER_ECO_AVG_FUEL_CURRENT",
    "C_METER_ECO_AVG_FUEL_1",
    "C_FUELCOMP_STATUS",
    "C_DISPLAY_UNIT",
    "C_DISPLAY_TRIPA",
    "C_TRICOM2_UNIT",
    "C_TRICOM_AVG_FUELA",
    "C_METER_ECO_TRIPA_OVERFLOW",
    "C_TRICOM_RANGE_UNIT",
    "C_TRICOM_RANGE",
    "C_PARK_BRAKE_WRN_RMD",
    "C_SEAT_BELT_WRN_RMD",
    "C_AS_SEAT_BELT_WRN_RMD",
    "EPB_REQ_INFO_AUTOREL",
    "EPB_REQ_INFO_MANREL",
    "EPB_ALIVE_COUNTER_1C2",
    "EPB_CHECKSUM_1C2",
    "ENG_ENG_COOLANT_TEMP",
    "ENG_FUEL_USED",
    "ENG_OILPURESSUR_LAMP_METER_INT",
    "ENG_ALIVE_COUNTER_324",
    "ENG_CHECKSUM_324",
    "C_LASTINPUT_AC",
    "C_DISP_AC",
    "C_FRFAN_AC",
    "C_DRTEMP_AC",
    "C_DRMAXHOT_AC",
    "C_DRMAXCOOL_AC",
    "C_ASTEMP_AC",
    "C_ASMAXHOT_AC",
    "C_ASMAXCOOL_AC",
    "C_DRMODE_AC",
    "C_ASMODE_AC",
    "C_SYNC_AC",
    "C_RECFRE_AC",
    "C_FRAC_AC",
    "C_FRFULLAUTO_AC",
    "C_FRFANAUTO_AC",
    "C_DRMODEAUTO_AC",
    "C_ASMODEAUTO_AC",
    "C_ACTIVE_AC",
    "C_RRDEF_AC",
    "C_FRDEF_AC",
    "C_ION_AC",
    "C_05TEMPSTEP_AC",
    "C_NORESPONSE_HARDSW_AC",
    "C_NORESPONSE_PANEL_AC",
    "C_NORESPONSE_VOICE_AC",
    "C_ACVARIATION",
    "C_LHRH_DISP",
    "C_ACSTATUS",
    "C_ACDIAG_HEADER",
    "C_ACDIAG_A1",
    "C_ACDIAG_A2",
    "C_ACDIAG_A3",
    "C_ACDIAG_A4",
    "C_ACDIAG_A5",
    "C_ACDIAG_A6",
    "C_ACDIAG_A7",
    "C_ACDIAG_A8",
    "C_ACDIAG_B1",
    "C_ACDIAG_B2",
    "C_ACDIAG_B3",
    "C_ACDIAG_B4",
    "C_ACDIAG_B5",
    "C_ACDIAG_B6",
    "C_ACDIAG_B7",
    "C_ACDIAG_B8",
    "C_ACDIAG_NO",
    "C_ACTEMPSHIFT",
    "C_ACSENS_ID",
    "C_ACSENS_VALUE",
    "C_ACTEMP_DR_FB",
    "C_ACTEMP_AS_FB",
    "C_ACTEMP_RR_FB",
    "C_ACMODE_DR_FB",
    "C_ACMODE_AS_FB",
    "C_ACMODE_RR_FB",
    "C_ACFAN_FR_FB",
    "C_ACFAN_RR_FB",
    "C_ACAUTO_FR_FB",
    "C_ACAUTO_RR_FB",
    "C_ACAC_FR_FB",
    "C_ACAC_RR_FB",
    "C_ACSYNC_FB",
    "C_ACRECFRS_FB",
    "C_ACRRDEF_FB",
    "C_ACFRDEF_FB",
    "C_CLIMATE_FB",
    "ENG_ECO_LIFETIME_TOTAL_SCO",
    "ENG_ECO_RESENT_DRIVE",
    "ENG_ECO_TOTAL_SCO",
    "ENG_ECO_CLASS_JUDGE",
    "ENG_ALIVE_COUNTER_384",
    "ENG_CHECKSUM_384",
    "ENG_ECO_MINUTE_AVE_SCO_UPDATE",
    "ENG_ECO_MINUTE_AVE_SCO",
    "ENG_ECO_ACCEL_SCO",
    "ENG_ECO_BRAKE_SCO",
    "ENG_ECO_IDLE_SCO",
    "ENG_ECO_ADVICE_MESSAGE_NUM",
    "ENG_ECO_ACCEL_ADVICE_MESSAGE_NUM",
    "ENG_ECO_BRAKE_ADVICE_MESSAGE_NUM",
    "ENG_ECO_IDLE_ADVICE_MESSAGE_NUM",
    "ENG_ALIVE_COUNTER_385",
    "ENG_CHECKSUM_385",
)

internal val receiveFields = mapOf(
    "speedInfoFromCan" to listOf("C_VSP", "C_NE", "C_ACGL"),
    "illInfoFromCan" to listOf("C_ILCANCEL", "C_ACILL", "C_THEATER", "C_ILSTEP", "C_WELCOMESTATUS", "C_ILSTEPMAX", "C_DAYTIME_ILCON", "C_ILSTEP_DAYTIME_MEMORY", "C_METER_ILL_CANCEL", "C_METER_ILL_STATUS", "C_METER_ILL_STEP", "C_METER_WELCOMESTATE"),
    "transmissionInfoFromCan" to listOf("C_ATP", "C_ATR", "C_ATN", "C_ATD", "C_AT3", "C_AT2", "C_AT1", "C_PBRAKE", "C_IG1METER", "C_ATMPRESS", "C_TRANSMISSION"),
    "steeringAngleFromCan" to listOf("C_STR_COMP_TRIM", "C_STR_COMP_CAL", "C_STR_STATE_OK", "C_FAIL_STEERING_SENSOR", "C_VSA_INHBIT_STR_SENSOR", "C_STR_ANGLE"),
    "micuBcmFromCan" to listOf("C_IG1", "C_NGST_CONNECTED", "C_BACKLTSW", "C_TURN_L_ONETOUCH", "C_TURN_R_ONETOUCH"),
    "metCustomFromCan" to listOf("C_MET_CUSTOM_ACC_BUZZER_STATUS", "C_MET_CUSTOM_ACC_SPEED_UNIT", "C_MET_CUSTOM_DWS_INIT_REQUEST", "C_MET_CUSTOM_LKAS_BUZZER_STATUS", "C_MET_CUSTOM_CC_ASL_SPEED_UNIT", "C_MET_CUSTOM_EPT1_INFO_STATUS", "C_MET_CUSTOM_AFP", "C_MET_CUSTOM_FCW_DISTANCE", "C_MET_CUSTOM_CMBS_DISTANCE", "C_MET_CUSTOM_SIF_STATUS", "C_MET_CUSTOM_SS30_OFF", "C_MET_CUSTOM_RDM_STATUS", "C_MET_CUSTOM_IACC_SETUP_STATUS", "C_MET_CUSTOM_REV_MATCH_STATUS", "C_MET_CUSTOM_FCANDAAS_STATUS"),
    "maintenanceFromCan" to listOf("C_MAINT_OIL_LIFE", "C_MAINT_INFO", "C_MAINT_DATA", "C_MAINT_UNIT", "C_MAINT_RESULT", "C_MAINT_SUBMAINT_A", "C_MAINT_SUBMAINT_B", "C_MAINT_SUBMAINT_0", "C_MAINT_SUBMAINT_1", "C_MAINT_SUBMAINT_2", "C_MAINT_SUBMAINT_3", "C_MAINT_SUBMAINT_4", "C_MAINT_SUBMAINT_5", "C_MAINT_SUBMAINT_6", "C_MAINT_SUBMAINT_7", "C_MAINT_SUBMAINT_8", "C_MAINT_SUBMAINT_9", "C_I_DISPLAY_CONDITION_MAINT", "C_I_CAR_CONDITION_MAINT", "C_EW_MAINT", "C_MAINT_DATE_UNIT", "C_MAINT_ITEM_A_APPLIED", "C_MAINT_ITEM_B_APPLIED", "C_MAINT_ITEM_0_APPLIED", "C_MAINT_ITEM_1_APPLIED", "C_MAINT_ITEM_2_APPLIED", "C_MAINT_ITEM_3_APPLIED", "C_MAINT_ITEM_4_APPLIED", "C_MAINT_ITEM_5_APPLIED", "C_MAINT_ITEM_6_APPLIED", "C_MAINT_ITEM_7_APPLIED", "C_MAINT_ITEM_8_APPLIED", "C_MAINT_ITEM_9_APPLIED"),
    "vinnoFromCan" to listOf("C_VINDATACOUNT", "C_VINBYTE2", "C_VINBYTE3", "C_VINBYTE4", "C_VINBYTE5", "C_VINBYTE6", "C_VINBYTE7", "C_UNREGISTERING", "C_FIEEPROMFAIL"),
    "hlswBcmFromCan" to listOf("C_TURNL", "C_TURNR"),
    "parksensFromCan" to listOf("C_DIST_FRONT_LEFT", "C_DIST_FRONT_RIGHT", "C_DIST_REAR_LEFT", "C_DIST_REAR_RIGHT", "C_DIST_FRONT_CENTER", "C_DIST_REAR_CENTER", "C_SOUND_FRONT", "C_SOUND_REAR", "C_APPOBJ_DISP_ID", "C_SYSTEM_STATUS"),
    "parksens2FromCan" to listOf("C_DIST_FRONT_LEFT", "C_DIST_FRONT_RIGHT", "C_DIST_FRONT_C_LEFT", "C_DIST_FRONT_C_RIGHT", "C_DIST_REAR_LEFT", "C_DIST_REAR_RIGHT", "C_DIST_REAR_C_LEFT", "C_DIST_REAR_C_RIGHT", "C_SYSTEM_STATUS"),
    "freezeInfoFromFCan" to listOf("ENG_FREEZE_LEVEL", "ENG_FREEZE_SYNCHRO_COUNTER", "ENG_DATA_COUNTER", "ENG_DATA_BYTE1", "ENG_DATA_BYTE2", "ENG_DATA_BYTE3", "ENG_DATA_BYTE4", "ENG_DATA_BYTE5", "ENG_DATA_BYTE6", "ENG_UN_REGISTERING", "ENG_EEPROM_FAIL", "ENG_ALIVE_COUNTER_40C", "ENG_CHECKSUM_40C"),
    "engineSpeedInfoFromFCan" to listOf("ENG_DRIVER_ACPEDAL_POSITION", "ENG_ENG_SPEED", "ENG_ENG_FAILCODE_MIL_INT", "ENG_SW_STATUS_BRAKE_NO", "ENG_IS_PROGRESS", "ENG_SW_STATUS_BRAKE_NC", "ENG_PGMFI_LAMP_METER_INT", "ENG_ALIVE_COUNTER_17C", "ENG_CHECKSUM_17C", "ENG_IS_PRE_PROGRESS"),
    "vehicleStabilityASSistInfoFromFCan" to listOf("VSA_MASTER_CYLINDER_PRESSURE", "VSA_ABS_EBD_ACT", "VSA_VSA_TCS_ACT", "VSA_WARN_STATUS_BRAKE", "VSA_WARN_STATUS_ABS", "VSA_WARN_STATUS_VSA", "VSA_MID_REQUEST_VSA", "VSA_WARN_STATUS_DWS", "VSA_WARN_STATUS_PUNCTURE", "VSA_ALIVE_COUNTER_1A4", "VSA_CHECKSUM_1A4"),
    "lkasStatusInfoFromFCan" to listOf("LKAS_STATUS_ADJ_MODE_33D", "LKAS_STATUS_FAILED_33D", "LKAS_STATUS_ACTIVE_33D", "LKAS_ALIVE_COUNTER_33D", "LKAS_CHECKSUM_33D"),
    "cvtFaultInfoFromFCan" to listOf("CVT_TRANS_MIL", "CVT_SHFT_IN_L", "CVT_SHFT_IN_S", "CVT_SHFT_IN_D", "CVT_SHFT_IN_NEUTRAL", "CVT_SHFT_IN_REVERSE", "CVT_SHFT_IN_PARKING", "CVT_GEAR_POSITION_IND_CVT", "CVT_RATIO_INFO_191", "CVT_ALIVE_COUNTER_191", "CVT_CHECKSUM_191"),
    "epsMidReqInfoFromFCan" to listOf("EPS_MID_REQ", "EPS_ALIVE_COUNTER_1AB", "EPS_CHECKSUM_1AB"),
    "adsWarnLampStatusInfoFromFCan" to listOf("ADS_WARN_LAMP_STATUS", "ADS_ALIVE_COUNTER_1CC", "ADS_CHECKSUM_1CC"),
    "meterDisplaySpeedInfoFromFCan" to listOf("METER_DISPLAY_SPEED"),
    "fobIdBcmFromCan" to listOf("C_FOB_ID"),
    "transmissionSpeedInfoFromFCan" to listOf("EAT_TRANS_SPEED_VNC", "EAT_TRANS_SPEED", "EAT_WARN_LAMP_STATUS", "EAT_ALIVE_COUNTER_158", "EAT_CHECKSUM_158"),
    "meterFuelLevelInfoFromFCan" to listOf("METER_FUEL_LEVEL", "METER_FUEL_LEVEL_RAW", "METER_SW_STATUS_BRAKE_FLUID", "METER_SW_STATUS_PARK_BRAKE", "METER_TURN_SIGNAL_R_TURN", "METER_TURN_SIGNAL_L_TURN", "METER_ALIVE_COUNTER_326", "METER_CHECKSUM_326"),
    "meterMidInfoFromFCan" to listOf("METER_MID_INFO", "METER_SEAT_BELT_WRN_RMD", "METER_PARK_BRAKE_WRN_RMD", "METER_WIPER_STATUS", "METER_AUTOWIP_STATUS", "METER_ALIVE_COUNTER_374", "METER_CHECKSUM_374"),
)

internal fun parserForReceiveId(frame: Int): String? = when (if ((frame and -256) == 318256128) 318256128 else frame) {
    318263376 -> "speedInfoFromCan"
    318264400 -> "illInfoFromCan"
    318263632 -> "transmissionInfoFromCan"
    318337360 -> "steeringAngleFromCan"
    318246936 -> "micuBcmFromCan"
    318246928 -> "micuBcmFromCan"
    318336336 -> "metCustomFromCan"
    318334800 -> "maintenanceFromCan"
    385376848 -> "vinnoFromCan"
    184053776 -> "hlswBcmFromCan"
    184053784 -> "hlswBcmFromCan"
    318285722 -> "parksensFromCan"
    318309018 -> "parksens2FromCan"
    4144 -> "freezeInfoFromFCan"
    1520 -> "engineSpeedInfoFromFCan"
    1680 -> "vehicleStabilityASSistInfoFromFCan"
    3316 -> "lkasStatusInfoFromFCan"
    1604 -> "cvtFaultInfoFromFCan"
    1708 -> "epsMidReqInfoFromFCan"
    1840 -> "adsWarnLampStatusInfoFromFCan"
    3108 -> "meterDisplaySpeedInfoFromFCan"
    318256128 -> "fobIdBcmFromCan"
    1376 -> "transmissionSpeedInfoFromFCan"
    3224 -> "meterFuelLevelInfoFromFCan"
    3536 -> "meterMidInfoFromFCan"
    else -> null
}

internal fun parseReceive(parser: String, d: IntArray, state: Int): Map<String, Int> = when (parser) {
    "speedInfoFromCan" -> speedInfoFromCan(d, state)
    "illInfoFromCan" -> illInfoFromCan(d, state)
    "transmissionInfoFromCan" -> transmissionInfoFromCan(d, state)
    "steeringAngleFromCan" -> steeringAngleFromCan(d, state)
    "micuBcmFromCan" -> micuBcmFromCan(d, state)
    "metCustomFromCan" -> metCustomFromCan(d, state)
    "maintenanceFromCan" -> maintenanceFromCan(d, state)
    "vinnoFromCan" -> vinnoFromCan(d, state)
    "hlswBcmFromCan" -> hlswBcmFromCan(d, state)
    "parksensFromCan" -> parksensFromCan(d, state)
    "parksens2FromCan" -> parksens2FromCan(d, state)
    "freezeInfoFromFCan" -> freezeInfoFromFCan(d, state)
    "engineSpeedInfoFromFCan" -> engineSpeedInfoFromFCan(d, state)
    "vehicleStabilityASSistInfoFromFCan" -> vehicleStabilityASSistInfoFromFCan(d, state)
    "lkasStatusInfoFromFCan" -> lkasStatusInfoFromFCan(d, state)
    "cvtFaultInfoFromFCan" -> cvtFaultInfoFromFCan(d, state)
    "epsMidReqInfoFromFCan" -> epsMidReqInfoFromFCan(d, state)
    "adsWarnLampStatusInfoFromFCan" -> adsWarnLampStatusInfoFromFCan(d, state)
    "meterDisplaySpeedInfoFromFCan" -> meterDisplaySpeedInfoFromFCan(d, state)
    "fobIdBcmFromCan" -> fobIdBcmFromCan(d, state)
    "transmissionSpeedInfoFromFCan" -> transmissionSpeedInfoFromFCan(d, state)
    "meterFuelLevelInfoFromFCan" -> meterFuelLevelInfoFromFCan(d, state)
    "meterMidInfoFromFCan" -> meterMidInfoFromFCan(d, state)
    else -> throw IllegalArgumentException("Unknown vehicle parser")
}

private fun speedInfoFromCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2 || state == 1 || state == 0) return emptyMap()
    return linkedMapOf(
        "C_VSP" to ((d[0] and 255).let { if (it == 255) -1 else it }),
        "C_NE" to ((((d[1] and 255) shl 8) + (d[2] and 255)).toShort().toInt()),
        "C_ACGL" to ((d[3] and 128) ushr 7),
    )
}

private fun illInfoFromCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "C_ILCANCEL" to ((d[0] and 128) ushr 7),
        "C_ACILL" to ((d[0] and 64) ushr 6),
        "C_THEATER" to ((d[0] and 32) ushr 5),
        "C_ILSTEP" to (d[0] and 31),
        "C_WELCOMESTATUS" to ((d[1] and 96) ushr 5),
        "C_ILSTEPMAX" to (d[1] and 31),
        "C_DAYTIME_ILCON" to ((d[2] and 128) ushr 7),
        "C_ILSTEP_DAYTIME_MEMORY" to ((d[4] and 248) ushr 3),
        "C_METER_ILL_CANCEL" to ((d[5] and 128) ushr 7),
        "C_METER_ILL_STATUS" to ((d[5] and 64) ushr 6),
        "C_METER_ILL_STEP" to (d[5] and 31),
        "C_METER_WELCOMESTATE" to ((d[6] and 240) ushr 4),
    )
}

private fun transmissionInfoFromCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "C_ATP" to ((d[0] and 192) ushr 6),
        "C_ATR" to ((d[0] and 48) ushr 4),
        "C_ATN" to ((d[0] and 12) ushr 2),
        "C_ATD" to (d[0] and 3),
        "C_AT3" to ((d[1] and 192) ushr 6),
        "C_AT2" to ((d[1] and 48) ushr 4),
        "C_AT1" to ((d[1] and 12) ushr 2),
        "C_PBRAKE" to ((d[1] and 2) ushr 1),
        "C_IG1METER" to (d[1] and 1),
        "C_ATMPRESS" to (d[3] and 255),
        "C_TRANSMISSION" to ((d[4] and 224) ushr 5),
    )
}

private fun steeringAngleFromCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2 || state == 0) return emptyMap()
    return linkedMapOf(
        "C_STR_COMP_TRIM" to ((d[0] and 128) ushr 7),
        "C_STR_COMP_CAL" to ((d[0] and 64) ushr 6),
        "C_STR_STATE_OK" to ((d[0] and 32) ushr 5),
        "C_FAIL_STEERING_SENSOR" to ((d[0] and 16) ushr 4),
        "C_VSA_INHBIT_STR_SENSOR" to ((d[0] and 8) ushr 3),
        "C_STR_ANGLE" to ((((d[1] and 255) shl 8) + (d[2] and 255)).toShort().toInt()),
    )
}

private fun micuBcmFromCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "C_IG1" to ((d[0] and 8) ushr 3),
        "C_NGST_CONNECTED" to (d[1] and 1),
        "C_BACKLTSW" to ((d[3] and 128) ushr 7),
        "C_TURN_L_ONETOUCH" to ((d[4] and 128) ushr 7),
        "C_TURN_R_ONETOUCH" to ((d[4] and 64) ushr 6),
    )
}

private fun metCustomFromCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2 || state == 1 || state == 0) return emptyMap()
    return linkedMapOf(
        "C_MET_CUSTOM_ACC_BUZZER_STATUS" to ((d[0] and 192) ushr 6),
        "C_MET_CUSTOM_ACC_SPEED_UNIT" to ((d[0] and 48) ushr 4),
        "C_MET_CUSTOM_DWS_INIT_REQUEST" to ((d[0] and 12) ushr 2),
        "C_MET_CUSTOM_LKAS_BUZZER_STATUS" to (d[0] and 3),
        "C_MET_CUSTOM_CC_ASL_SPEED_UNIT" to ((d[1] and 192) ushr 6),
        "C_MET_CUSTOM_EPT1_INFO_STATUS" to ((d[1] and 48) ushr 4),
        "C_MET_CUSTOM_AFP" to ((d[1] and 14) ushr 1),
        "C_MET_CUSTOM_FCW_DISTANCE" to ((d[2] and 224) ushr 5),
        "C_MET_CUSTOM_CMBS_DISTANCE" to ((d[2] and 28) ushr 2),
        "C_MET_CUSTOM_SIF_STATUS" to (((d[2] and 3) shl 1) + ((d[3] and 128) ushr 7)),
        "C_MET_CUSTOM_SS30_OFF" to ((d[3] and 96) ushr 5),
        "C_MET_CUSTOM_RDM_STATUS" to (if ((d[3] and 28) ushr 2 == 0) ((d[5] and 224) ushr 5) else (d[3] and 28) ushr 2),
        "C_MET_CUSTOM_IACC_SETUP_STATUS" to ((d[4] and 96) ushr 5),
        "C_MET_CUSTOM_REV_MATCH_STATUS" to ((d[4] and 24) ushr 3),
        "C_MET_CUSTOM_FCANDAAS_STATUS" to (d[4] and 7),
    )
}

private fun maintenanceFromCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "C_MAINT_OIL_LIFE" to ((d[0] and 240) ushr 4),
        "C_MAINT_INFO" to ((d[0] and 14) ushr 1),
        "C_MAINT_DATA" to (((d[0] and 1) shl 16) + ((d[1] and 255) shl 8) + (d[2] and 255)),
        "C_MAINT_UNIT" to ((d[3] and 192) ushr 6),
        "C_MAINT_RESULT" to ((d[3] and 48) ushr 4),
        "C_MAINT_SUBMAINT_A" to ((d[3] and 8) ushr 3),
        "C_MAINT_SUBMAINT_B" to ((d[3] and 4) ushr 2),
        "C_MAINT_SUBMAINT_0" to ((d[3] and 2) ushr 1),
        "C_MAINT_SUBMAINT_1" to (d[3] and 1),
        "C_MAINT_SUBMAINT_2" to ((d[4] and 128) ushr 7),
        "C_MAINT_SUBMAINT_3" to ((d[4] and 64) ushr 6),
        "C_MAINT_SUBMAINT_4" to ((d[4] and 32) ushr 5),
        "C_MAINT_SUBMAINT_5" to ((d[4] and 16) ushr 4),
        "C_MAINT_SUBMAINT_6" to ((d[4] and 8) ushr 3),
        "C_MAINT_SUBMAINT_7" to ((d[4] and 4) ushr 2),
        "C_MAINT_SUBMAINT_8" to ((d[4] and 2) ushr 1),
        "C_MAINT_SUBMAINT_9" to (d[4] and 1),
        "C_I_DISPLAY_CONDITION_MAINT" to ((d[5] and 240) ushr 4),
        "C_I_CAR_CONDITION_MAINT" to ((d[5] and 8) ushr 3),
        "C_EW_MAINT" to (d[5] and 7),
        "C_MAINT_DATE_UNIT" to ((d[6] and 192) ushr 6),
        "C_MAINT_ITEM_A_APPLIED" to ((d[6] and 8) ushr 3),
        "C_MAINT_ITEM_B_APPLIED" to ((d[6] and 4) ushr 2),
        "C_MAINT_ITEM_0_APPLIED" to ((d[6] and 2) ushr 1),
        "C_MAINT_ITEM_1_APPLIED" to (d[6] and 1),
        "C_MAINT_ITEM_2_APPLIED" to ((d[7] and 128) ushr 7),
        "C_MAINT_ITEM_3_APPLIED" to ((d[7] and 64) ushr 6),
        "C_MAINT_ITEM_4_APPLIED" to ((d[7] and 32) ushr 5),
        "C_MAINT_ITEM_5_APPLIED" to ((d[7] and 16) ushr 4),
        "C_MAINT_ITEM_6_APPLIED" to ((d[7] and 8) ushr 3),
        "C_MAINT_ITEM_7_APPLIED" to ((d[7] and 4) ushr 2),
        "C_MAINT_ITEM_8_APPLIED" to ((d[7] and 2) ushr 1),
        "C_MAINT_ITEM_9_APPLIED" to (d[7] and 1),
    )
}

private fun vinnoFromCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2 || state == 1 || state == 0) return emptyMap()
    return linkedMapOf(
        "C_VINDATACOUNT" to (d[0] and 15),
        "C_VINBYTE2" to (d[1] and 255),
        "C_VINBYTE3" to (d[2] and 255),
        "C_VINBYTE4" to (d[3] and 255),
        "C_VINBYTE5" to (d[4] and 255),
        "C_VINBYTE6" to (d[5] and 255),
        "C_VINBYTE7" to (d[6] and 255),
        "C_UNREGISTERING" to ((d[7] and 128) ushr 7),
        "C_FIEEPROMFAIL" to ((d[7] and 64) ushr 6),
    )
}

private fun hlswBcmFromCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "C_TURNL" to ((d[1] and 128) ushr 7),
        "C_TURNR" to ((d[1] and 64) ushr 6),
    )
}

private fun parksensFromCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "C_DIST_FRONT_LEFT" to ((d[0] and 240) ushr 4),
        "C_DIST_FRONT_RIGHT" to (d[0] and 15),
        "C_DIST_REAR_LEFT" to ((d[1] and 240) ushr 4),
        "C_DIST_REAR_RIGHT" to (d[1] and 15),
        "C_DIST_FRONT_CENTER" to ((d[2] and 240) ushr 4),
        "C_DIST_REAR_CENTER" to (d[2] and 15),
        "C_SOUND_FRONT" to ((d[3] and 240) ushr 4),
        "C_SOUND_REAR" to (d[3] and 15),
        "C_APPOBJ_DISP_ID" to ((d[4] and 24) ushr 3),
        "C_SYSTEM_STATUS" to (d[4] and 7),
    )
}

private fun parksens2FromCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2 || state == 1 || state == 0) return emptyMap()
    return linkedMapOf(
        "C_DIST_FRONT_LEFT" to ((d[0] and 240) ushr 4),
        "C_DIST_FRONT_RIGHT" to (d[0] and 15),
        "C_DIST_FRONT_C_LEFT" to ((d[1] and 240) ushr 4),
        "C_DIST_FRONT_C_RIGHT" to (d[1] and 15),
        "C_DIST_REAR_LEFT" to ((d[2] and 240) ushr 4),
        "C_DIST_REAR_RIGHT" to (d[2] and 15),
        "C_DIST_REAR_C_LEFT" to ((d[3] and 240) ushr 4),
        "C_DIST_REAR_C_RIGHT" to (d[3] and 15),
        "C_SYSTEM_STATUS" to (d[5] and 7),
    )
}

private fun freezeInfoFromFCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2 || state == 0) return emptyMap()
    return linkedMapOf(
        "ENG_FREEZE_LEVEL" to ((d[0] and 192) ushr 6),
        "ENG_FREEZE_SYNCHRO_COUNTER" to ((d[0] and 48) ushr 4),
        "ENG_DATA_COUNTER" to (d[0] and 15),
        "ENG_DATA_BYTE1" to (d[1] and 255),
        "ENG_DATA_BYTE2" to (d[2] and 255),
        "ENG_DATA_BYTE3" to (d[3] and 255),
        "ENG_DATA_BYTE4" to (d[4] and 255),
        "ENG_DATA_BYTE5" to (d[5] and 255),
        "ENG_DATA_BYTE6" to (d[6] and 255),
        "ENG_UN_REGISTERING" to ((d[7] and 128) ushr 7),
        "ENG_EEPROM_FAIL" to ((d[7] and 64) ushr 6),
        "ENG_ALIVE_COUNTER_40C" to ((d[7] and 48) ushr 4),
        "ENG_CHECKSUM_40C" to (d[7] and 15),
    )
}

private fun engineSpeedInfoFromFCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "ENG_DRIVER_ACPEDAL_POSITION" to (d[0] and 255),
        "ENG_ENG_SPEED" to (((d[2] and 255) shl 8) + (d[3] and 255)),
        "ENG_ENG_FAILCODE_MIL_INT" to ((d[4] and 32) ushr 5),
        "ENG_SW_STATUS_BRAKE_NO" to (d[4] and 1),
        "ENG_IS_PROGRESS" to ((d[5] and 128) ushr 7),
        "ENG_SW_STATUS_BRAKE_NC" to ((d[6] and 32) ushr 5),
        "ENG_PGMFI_LAMP_METER_INT" to ((d[7] and 128) ushr 7),
        "ENG_ALIVE_COUNTER_17C" to ((d[7] and 48) ushr 4),
        "ENG_CHECKSUM_17C" to (d[7] and 15),
        "ENG_IS_PRE_PROGRESS" to ((d[5] and 32) ushr 5),
    )
}

private fun vehicleStabilityASSistInfoFromFCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "VSA_MASTER_CYLINDER_PRESSURE" to (((d[0] and 15) shl 8) + (d[1] and 255)),
        "VSA_ABS_EBD_ACT" to ((d[2] and 2) ushr 1),
        "VSA_VSA_TCS_ACT" to (d[2] and 1),
        "VSA_WARN_STATUS_BRAKE" to ((d[3] and 128) ushr 7),
        "VSA_WARN_STATUS_ABS" to ((d[3] and 64) ushr 6),
        "VSA_WARN_STATUS_VSA" to ((d[3] and 32) ushr 5),
        "VSA_MID_REQUEST_VSA" to ((d[3] and 8) ushr 3),
        "VSA_WARN_STATUS_DWS" to ((d[3] and 4) ushr 2),
        "VSA_WARN_STATUS_PUNCTURE" to ((d[3] and 2) ushr 1),
        "VSA_ALIVE_COUNTER_1A4" to ((d[7] and 48) ushr 4),
        "VSA_CHECKSUM_1A4" to (d[7] and 15),
    )
}

private fun lkasStatusInfoFromFCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "LKAS_STATUS_ADJ_MODE_33D" to ((d[0] and 32) ushr 5),
        "LKAS_STATUS_FAILED_33D" to ((d[0] and 2) ushr 1),
        "LKAS_STATUS_ACTIVE_33D" to (d[0] and 1),
        "LKAS_ALIVE_COUNTER_33D" to ((d[3] and 48) ushr 4),
        "LKAS_CHECKSUM_33D" to (d[3] and 15),
    )
}

private fun cvtFaultInfoFromFCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "CVT_TRANS_MIL" to ((d[0] and 128) ushr 7),
        "CVT_SHFT_IN_L" to ((d[0] and 32) ushr 5),
        "CVT_SHFT_IN_S" to ((d[0] and 16) ushr 4),
        "CVT_SHFT_IN_D" to ((d[0] and 8) ushr 3),
        "CVT_SHFT_IN_NEUTRAL" to ((d[0] and 4) ushr 2),
        "CVT_SHFT_IN_REVERSE" to ((d[0] and 2) ushr 1),
        "CVT_SHFT_IN_PARKING" to (d[0] and 1),
        "CVT_GEAR_POSITION_IND_CVT" to ((d[1] and 240) ushr 4),
        "CVT_RATIO_INFO_191" to (d[3] and 255),
        "CVT_ALIVE_COUNTER_191" to ((d[7] and 48) ushr 4),
        "CVT_CHECKSUM_191" to (d[7] and 15),
    )
}

private fun epsMidReqInfoFromFCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "EPS_MID_REQ" to ((d[0] and 4) ushr 2),
        "EPS_ALIVE_COUNTER_1AB" to ((d[2] and 48) ushr 4),
        "EPS_CHECKSUM_1AB" to (d[2] and 15),
    )
}

private fun adsWarnLampStatusInfoFromFCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "ADS_WARN_LAMP_STATUS" to ((d[0] and 64) ushr 6),
        "ADS_ALIVE_COUNTER_1CC" to ((d[2] and 48) ushr 4),
        "ADS_CHECKSUM_1CC" to (d[2] and 15),
    )
}

private fun meterDisplaySpeedInfoFromFCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "METER_DISPLAY_SPEED" to (((d[4] and 255) shl 8) + (d[5] and 255)),
    )
}

private fun fobIdBcmFromCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "C_FOB_ID" to ((d[0] and 224) ushr 5),
    )
}

private fun transmissionSpeedInfoFromFCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "EAT_TRANS_SPEED_VNC" to (((d[0] and 255) shl 8) + (d[1] and 255)),
        "EAT_TRANS_SPEED" to (((d[4] and 255) shl 8) + (d[5] and 255)),
        "EAT_WARN_LAMP_STATUS" to ((d[7] and 128) ushr 7),
        "EAT_ALIVE_COUNTER_158" to ((d[7] and 48) ushr 4),
        "EAT_CHECKSUM_158" to (d[7] and 15),
    )
}

private fun meterFuelLevelInfoFromFCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "METER_FUEL_LEVEL" to (d[0] and 255),
        "METER_FUEL_LEVEL_RAW" to (d[1] and 255),
        "METER_SW_STATUS_BRAKE_FLUID" to ((d[3] and 64) ushr 6),
        "METER_SW_STATUS_PARK_BRAKE" to ((d[3] and 32) ushr 5),
        "METER_TURN_SIGNAL_R_TURN" to ((d[3] and 8) ushr 3),
        "METER_TURN_SIGNAL_L_TURN" to ((d[3] and 4) ushr 2),
        "METER_ALIVE_COUNTER_326" to ((d[7] and 48) ushr 4),
        "METER_CHECKSUM_326" to (d[7] and 15),
    )
}

private fun meterMidInfoFromFCan(d: IntArray, state: Int): Map<String, Int> {
    if (state == 2) return emptyMap()
    return linkedMapOf(
        "METER_MID_INFO" to (d[4] and 255),
        "METER_SEAT_BELT_WRN_RMD" to ((d[5] and 2) ushr 1),
        "METER_PARK_BRAKE_WRN_RMD" to (d[5] and 1),
        "METER_WIPER_STATUS" to ((d[6] and 48) ushr 4),
        "METER_AUTOWIP_STATUS" to (d[6] and 7),
        "METER_ALIVE_COUNTER_374" to ((d[7] and 48) ushr 4),
        "METER_CHECKSUM_374" to (d[7] and 15),
    )
}
