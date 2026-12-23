
package com.ohyooo.my16ada.sdk.headunit

import com.ohyooo.my16ada.sdk.DataState
import com.ohyooo.my16ada.sdk.Reading


public object HeadUnitDecoder {
    private const val TYPE_LIGHT = 5
    private const val TYPE_SPEED_PULSE = 65536
    private const val TYPE_GPS_ACCURACY = 65541
    private const val GPS_ACCURACY_GROUP_SIZE = 3
    private const val GPS_ACCURACY_INVALID_BITS = 0x4f7f8000
    internal val halTypes = mapOf(4 to "A3G4250D 陀螺仪", TYPE_SPEED_PULSE to "车速脉冲", 65537 to "车辆信号",
        65542 to "陀螺仪温度", TYPE_GPS_ACCURACY to "GPS Accuracy")
    internal fun canonical(type: Int) = if (type == 65539) 4 else type
    private val names = mapOf(
        1 to listOf("加速度 X","加速度 Y","加速度 Z"),
        2 to listOf("磁场 X","磁场 Y","磁场 Z"),
        3 to listOf("方位","俯仰","横滚"),
        4 to listOf("陀螺仪 X","陀螺仪 Y","陀螺仪 Z"),
        TYPE_LIGHT to listOf("照度"), 6 to listOf("气压"), 7 to listOf("设备温度"),
        8 to listOf("接近距离"), 9 to listOf("重力 X","重力 Y","重力 Z"),
        10 to listOf("线加速度 X","线加速度 Y","线加速度 Z"),
        11 to listOf("旋转向量 X","旋转向量 Y","旋转向量 Z"),
        12 to listOf("相对湿度"), 13 to listOf("环境温度"),
        TYPE_SPEED_PULSE to listOf("车速脉冲原值"), 65537 to listOf("倒车信号","驻车信号","ACC 信号"),
        65542 to listOf("陀螺仪温度原值"), TYPE_GPS_ACCURACY to List(6) { "GPS Accuracy 原值 [$it]" }
    )
    private val units = mapOf(1 to "m/s²", 2 to "µT", 3 to "°", 4 to "rad/s",
        TYPE_LIGHT to "lx", 6 to "hPa", 7 to "°C", 8 to "cm", 9 to "m/s²", 10 to "m/s²",
        12 to "%", 13 to "°C")

    internal fun supported(type: Int) = names.containsKey(canonical(type))

    public fun sensor(type: Int, values: FloatArray): List<Reading> {
        val t = canonical(type)
        val labels = names[t] ?: return listOf(Reading("hu.sensor.$t", "未知传感器", "传感器",
            null, state = DataState.UNSUPPORTED, source = "SensorEvent.type=$type", detail = "该类型没有已核实的字段布局"))
        return labels.mapIndexed { i, label ->
            val value = values.getOrNull(i)

            val peer = if (t == TYPE_GPS_ACCURACY) when (i % GPS_ACCURACY_GROUP_SIZE) {
                0 -> values.getOrNull(i + 1)
                1 -> values.getOrNull(i - 1)
                else -> null
            } else null
            val problem = when {
                value == null -> "缺少 values[$i]"
                !value.isFinite() -> "非有限值"
                t == TYPE_LIGHT && value < 0f -> "照度小于 0 lx"
                t == TYPE_SPEED_PULSE &&
                    (value < Int.MIN_VALUE.toFloat() || value > Int.MAX_VALUE.toFloat() || value % 1f != 0f) ->
                    "不符合 HAL 的 int32 → float32 脉冲格式"
                t == 65537 && value != 0f && value != 1f -> "信号不在 0/1 范围内"
                t == TYPE_GPS_ACCURACY && value.toRawBits() == GPS_ACCURACY_INVALID_BITS -> "HAL 异常位型 0x4f7f8000"
                peer != null && peer.isFinite() && peer.toRawBits() != GPS_ACCURACY_INVALID_BITS &&
                    peer.toRawBits() != value.toRawBits() -> "同组前两个精度分量的原值不一致"
                else -> null
            }
            val note = when (t) {
                TYPE_SPEED_PULSE -> "int32 转 float32 可能舍入，脉冲不等于车速"
                65537 -> "掩码 " + (1 shl i) + "，0 未置位，1 置位"
                65542 -> "HAL 返回 41 − int8(input_event.value)，单位未确认"
                TYPE_GPS_ACCURACY -> "第 " + (i / GPS_ACCURACY_GROUP_SIZE + 1) + " 组分量 " +
                    (if (i % GPS_ACCURACY_GROUP_SIZE == 2) "2a" else "a/√2") + "，单位未确认"
                4 -> "Android 角速度，MY16ADA 事件存在 4 → 65539 映射"
                else -> "Android SensorEvent"
            }
            Reading("hu.sensor.$t.$i", label, "传感器",
                if (problem != null) null else if (t == 65537) value!!.toInt().toString() else value.toString(),
                units[t], when {
                    problem == null -> DataState.OK
                    value == null && (t == TYPE_SPEED_PULSE || t == TYPE_GPS_ACCURACY) -> DataState.UNAVAILABLE
                    else -> DataState.INVALID
                },
                "SensorEvent.type=$type values[$i]", detail = problem ?: note, valueType = "Float")
        }
    }
}
