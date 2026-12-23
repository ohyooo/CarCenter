package com.ohyooo.my16ada.preview

import android.content.Context
import android.content.SharedPreferences


internal object TurnCameraPreference {
    private const val FILE = "camera_preferences"
    const val KEY = "turn_camera_enabled"

    private const val POWER = "manual_preview_power"

    fun powerEnabled(context: Context): Boolean = preferences(context).getBoolean(POWER, false)

    fun setPowerEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(POWER, enabled).apply()
    }

    fun preferences(context: Context): SharedPreferences =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = isEnabled(preferences(context))

    fun setEnabled(context: Context, enabled: Boolean) = setEnabled(preferences(context), enabled)

    internal fun isEnabled(store: SharedPreferences): Boolean = store.getBoolean(KEY, true)

    internal fun setEnabled(store: SharedPreferences, enabled: Boolean) {
        store.edit().putBoolean(KEY, enabled).apply()
    }
}
