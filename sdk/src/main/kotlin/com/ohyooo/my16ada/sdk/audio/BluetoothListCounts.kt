
package com.ohyooo.my16ada.sdk.audio

import java.util.Collections


public object BluetoothListCounts {
    internal const val SOURCE = 19
    internal const val COUNT_QUERY = 139
    internal const val FILTERED_COUNT_QUERY = 140

    private const val FOLDER_CURRENT = 0
    private const val FOLDER_LIST = 9
    private const val CURRENT_PATH = 41

    internal val selectors: Map<Int, String> = Collections.unmodifiableMap(linkedMapOf(
        FOLDER_CURRENT to "列表 0", FOLDER_LIST to "列表 9", CURRENT_PATH to "列表 41"
    ))
    internal val countChannels: List<String> = channels(COUNT_QUERY)
    internal val filteredCountChannels: List<String> = channels(FILTERED_COUNT_QUERY)

    private fun channel(query: Int, kind: Int) = "hu.av.$query.$kind"

    private fun channels(query: Int): List<String> =
        Collections.unmodifiableList(selectors.keys.map { channel(query, it) })

    public fun matches(id: String): Boolean = id in countChannels || id in filteredCountChannels

    internal fun isCountQuery(code: Int): Boolean = code == COUNT_QUERY || code == FILTERED_COUNT_QUERY

    internal fun invalidatedBy(kind: Int, status: String?): List<String> {
        if (status != "0" && !(status == "3" && (kind == FOLDER_LIST || kind == CURRENT_PATH))) return emptyList()
        return when (kind) {
            FOLDER_CURRENT, FOLDER_LIST -> listOf(
                channel(COUNT_QUERY, FOLDER_CURRENT), channel(COUNT_QUERY, FOLDER_LIST),
                channel(FILTERED_COUNT_QUERY, FOLDER_CURRENT), channel(FILTERED_COUNT_QUERY, FOLDER_LIST)
            )
            CURRENT_PATH -> listOf(channel(COUNT_QUERY, CURRENT_PATH), channel(FILTERED_COUNT_QUERY, CURRENT_PATH))
            else -> emptyList()
        }
    }
}
