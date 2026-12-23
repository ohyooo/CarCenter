
package com.ohyooo.my16ada.sdk.headunit

import com.ohyooo.my16ada.sdk.ReadTrace
import android.os.Parcel


internal fun supplementalPayload(method: String, parcel: Parcel, showLocationDetails: Boolean): Map<String, Any?> {
    require(parcel.dataAvail() <= 1024 * 1024) { "Road frame exceeds Binder bound" }
    val input = object : RoadInput {
        override fun int(): Int = parcel.number()
        override fun long(): Long { parcel.need(8); return parcel.readLong() }
        override fun double(): Double { parcel.need(8); return parcel.readDouble() }
        override fun text(keep: Boolean): String? {
            val start = parcel.dataPosition()
            val count = int()
            if (count == -1) return null
            require(count in 0..16384) { "Road text limit" }
            val size = (count * 2 + 5) and -4
            parcel.need(size)
            if (!keep) { parcel.setDataPosition(parcel.dataPosition() + size); return null }
            parcel.setDataPosition(start)
            return requireNotNull(parcel.readString()).also { require(it.length == count && parcel.dataPosition() == start + 4 + size) }
        }
        override fun bytes(): ByteArray? {
            val start = parcel.dataPosition()
            val count = int()
            if (count == -1) return null
            require(count in 0..65536) { "IBCN payload limit" }
            parcel.need((count + 3) and -4)
            parcel.setDataPosition(start)
            return requireNotNull(parcel.createByteArray()).also { require(it.size == count) }
        }
    }
    val fields = when (method) {
        "getLastThirdPartyAudioFunctionIntent" -> audioIntentSummary(input, parcel)
        "getHelpnetSettingCurrentEmergencyUrl", "getHelpnetSettingNewEmergencyUrl",
        "getHelpnetSettingCurrentSupportUrl", "getHelpnetSettingNewSupportUrl" -> helpnetSummary(input)
        else -> RoadPayload(input, showLocationDetails).decode(method)
    }
    require(parcel.dataAvail() == 0) { "Unexpected trailing supplemental payload" }
    return fields
}


private fun audioIntentSummary(input: RoadInput, parcel: Parcel): Map<String, Any?> {
    val present = input.int()
    require(present == 0 || present == 1)
    if (present == 0) return mapOf("present" to false)
    val result = linkedMapOf<String, Any?>("present" to true, "action" to input.text())
    when (input.int()) {
        0 -> Unit
        1 -> input.text(false)
        2 -> { input.text(false); repeat(2) { skipUriPart(input) } }
        3 -> { input.text(false); repeat(4) { skipUriPart(input) } }
        else -> error("Unknown MY16ADA URI representation")
    }
    result["mimeType"] = input.text()
    result["flags"] = input.int()
    result["package"] = input.text()
    val componentPackage = input.text()
    result["componentPackage"] = componentPackage
    if (componentPackage != null) result["componentClass"] = input.text()
    when (input.int()) {
        0 -> Unit
        1 -> repeat(4) { input.int() }
        else -> error("Invalid source bounds")
    }
    val count = input.int()
    require(count in 0..256)
    result["categoryCount"] = count
    repeat(count) { result["category.$it"] = input.text() }


    parcel.need(12)
    val hasSelector = input.int()
    require(hasSelector in 0..1)
    if (hasSelector == 1) {
        parcel.setDataPosition(parcel.dataSize())
        return result
    }
    val hasClip = input.int()
    require(hasClip in 0..1)
    if (hasClip == 1) {
        parcel.need(8)
        parcel.setDataPosition(parcel.dataSize())
        return result
    }
    val extrasSize = input.int()
    if (extrasSize != -1) {
        require(extrasSize >= 0 && input.int() == ANDROID_BUNDLE_MAGIC && parcel.dataAvail() == extrasSize)
        parcel.setDataPosition(parcel.dataSize())
    }
    return result
}

private fun skipUriPart(input: RoadInput) {
    when (input.int()) {
        0 -> { input.text(false); input.text(false) }
        1, 2 -> input.text(false)
        else -> error("Unexpected MY16ADA URI part")
    }
}


private fun helpnetSummary(input: RoadInput): Map<String, Any?> {
    val value = input.text() ?: return mapOf("present" to null)
    if (value.isEmpty()) return mapOf("present" to false)
    val uri = try { java.net.URI(value) } catch (caught: java.net.URISyntaxException) {
        ReadTrace.failure(caught)
        return mapOf("present" to true, "originAvailable" to false)
    }
    val valid = !uri.host.isNullOrBlank() &&
        (uri.scheme.equals("http", true) || uri.scheme.equals("https", true))
    if (!valid) return mapOf("present" to true, "originAvailable" to false)
    return mapOf("present" to true, "originAvailable" to true,
        "scheme" to uri.scheme, "host" to uri.host)
}
