
package com.ohyooo.my16ada.sdk.headunit

import java.util.Collections


public enum class AndroidSection(public val key: String) {
    BUILD("build"), RUNTIME("runtime"), SCREEN("screen"), DISPLAY("displays"),
    RAM("ram"), STORAGE("storage"), POWER("power"), BATTERY("battery"),
    AUDIO("audio"), NETWORK("network"), WIFI("wifi"), BLUETOOTH("bt"),
    USB("usb"), GPS("gps"), FEATURES("features"), UI("ui"), VIBRATOR("vibrator"),
    INPUT("input"), NETWORKS("networks"), TRAFFIC("traffic"), AUDIO_CODECS("audioCodecs"),
    AUDIO_EFFECTS("audioEffects"), BLUETOOTH_PROFILES("bt.profile"),
    MEDIA_KEYS("mediaKeys"), AUDIO_POLICY("audioPolicy"), PLATFORM("platform"), APPLICATION("application");


    public val isAudioSection: Boolean get() = when (this) {
        AUDIO, AUDIO_POLICY, AUDIO_EFFECTS, AUDIO_CODECS, MEDIA_KEYS, BLUETOOTH_PROFILES -> true
        else -> false
    }


    internal val stateKey get() = if (this == WIFI) "status" else "state"
    private val channel = "hu.$key"
    internal val channelPrefix = "$channel."
    public val stateId: String get() = channelPrefix + stateKey
    public val errorId: String get() = channelPrefix + "error"

    public companion object {
        private val bySpecificity = entries.sortedByDescending { it.key.length }


        public fun forPrefix(prefix: String): AndroidSection? {
            if (prefix.startsWith(WIFI.channelPrefix)) {
                val key = prefix.substringAfter(WIFI.channelPrefix).substringBefore('.')
                if (key == "state" || key.toIntOrNull() != null) return null
            }
            return bySpecificity.firstOrNull { prefix == it.channel || prefix.startsWith(it.channelPrefix) }
        }


        public fun statusIdsFor(prefixes: Collection<String>): List<String> {
            val ids = linkedSetOf<String>()
            for (prefix in prefixes) {
                if (prefix == "hu.sensor" || prefix.startsWith("hu.sensor.")) {
                    ids.add("hu.sensors.state")
                    continue
                }
                val section = forPrefix(prefix) ?: continue
                ids.add(section.stateId)
                ids.add(section.errorId)
            }
            return Collections.unmodifiableList(ids.toList())
        }
    }
}
