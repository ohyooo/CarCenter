package com.ohyooo.my16ada.preview

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.ohyooo.my16ada.R
import java.util.concurrent.Executors

internal enum class BackgroundRetention(val delayMillis: Long?, val optionId: Int, val label: Int) {
    IMMEDIATE(0L, R.id.dialog_retention_0, R.string.dlg_retention_0),
    ONE_MINUTE(60_000L, R.id.dialog_retention_1, R.string.dlg_retention_1),
    TWO_MINUTES(120_000L, R.id.dialog_retention_2, R.string.dlg_retention_2),
    THREE_MINUTES(180_000L, R.id.dialog_retention_3, R.string.dlg_retention_3),
    FOUR_MINUTES(240_000L, R.id.dialog_retention_4, R.string.dlg_retention_4),
    FIVE_MINUTES(300_000L, R.id.dialog_retention_5, R.string.dlg_retention_5),
    KEEP(null, R.id.dialog_retention_6, R.string.dlg_retention_6);
}

internal fun remainingBackgroundRetentionMillis(
    policy: BackgroundRetention?, enteredAt: Long?, elapsedNow: Long,
): Long? {
    val delay = policy?.delayMillis ?: return null
    val entered = enteredAt ?: return null
    return (delay - (elapsedNow - entered).coerceAtLeast(0L)).coerceAtLeast(0L)
}

internal class PreviewSettings(
    context: Context,
    changed: (saveFailed: Boolean) -> Unit,
) {
    private val store = preferences(context)
    init { store.listeners.add(changed) }

    val snapshot: PreferenceState get() = store.state
    val saving: Boolean get() = snapshot.pending != null
    val bootEnabled: Boolean get() = snapshot.confirmed.bootEnabled
    val rootAllowed: Boolean get() = snapshot.confirmed.rootAllowed
    val estimatedGearEnabled: Boolean get() = snapshot.confirmed.estimatedGearEnabled
    val retention: BackgroundRetention? get() = snapshot.confirmed.retention


    val rootAllowedForNewSession: Boolean get() = snapshot.rootAllowedForNewSession
    fun reloadIdle() = store.reloadIdle()

    fun setBoot(value: Boolean) = write(snapshot.confirmed.copy(bootEnabled = value))
    fun setRootPreference(value: Boolean) = write(snapshot.confirmed.copy(rootAllowed = value))
    fun setEstimatedGear(value: Boolean) = write(snapshot.confirmed.copy(estimatedGearEnabled = value))
    fun setRetention(value: BackgroundRetention) = write(snapshot.confirmed.copy(retention = value))

    private fun write(next: Values) {
        store.write(next)
    }

    data class Values(
        val bootEnabled: Boolean,
        val rootAllowed: Boolean,
        val estimatedGearEnabled: Boolean,
        val retention: BackgroundRetention?,
    )

    data class PreferenceState(val confirmed: Values, val pending: Values? = null) {
        val rootAllowedForNewSession: Boolean get() = confirmed.rootAllowed && pending?.rootAllowed != false
    }


    private class PreferenceStore(private val prefs: SharedPreferences) {
        private val main = Handler(Looper.getMainLooper())
        private val writer = Executors.newSingleThreadExecutor()
        val listeners = linkedSetOf<(Boolean) -> Unit>()
        var state = PreferenceState(read())
            private set

        private fun read(): Values {
            val retention = prefs.getString(RETENTION, null)
            return Values(
                prefs.getBoolean(BOOT, false),
                prefs.getBoolean(ROOT, false),
                prefs.getBoolean(ESTIMATED_GEAR, true),
                BackgroundRetention.entries.firstOrNull { it.name == retention },
            )
        }

        fun reloadIdle() {
            if (state.pending == null) state = PreferenceState(read())
        }

        @SuppressLint("ApplySharedPref")
        fun write(next: Values) {
            val current = state
            val previous = current.confirmed
            if (current.pending != null || next == previous) return
            state = current.copy(pending = next)
            notifyListeners(false)
            writer.execute {
                val saved = try { delta(previous, next).commit() } catch (e: RuntimeException) {
                    Log.w(TAG, "Settings save rejected", e)
                    false
                }
                if (!saved) {

                    try { delta(next, previous).apply() }
                    catch (e: RuntimeException) { Log.w(TAG, "Settings restore rejected", e) }
                }
                main.post {
                    state = PreferenceState(if (saved) next else previous)
                    notifyListeners(!saved)
                }
            }
        }

        private fun delta(previous: Values, next: Values): SharedPreferences.Editor = prefs.edit().apply {
            if (previous.bootEnabled != next.bootEnabled) putBoolean(BOOT, next.bootEnabled)
            if (previous.rootAllowed != next.rootAllowed) putBoolean(ROOT, next.rootAllowed)
            if (previous.estimatedGearEnabled != next.estimatedGearEnabled)
                putBoolean(ESTIMATED_GEAR, next.estimatedGearEnabled)
            if (previous.retention != next.retention) {
                if (next.retention == null) remove(RETENTION) else putString(RETENTION, next.retention.name)
            }
        }

        private fun notifyListeners(failed: Boolean) {
            listeners.toList().forEach { it(failed) }
        }
    }

    companion object {
        private const val FILE = "preview_settings"
        private const val BOOT = "launch_at_boot"
        private const val ROOT = "allow_existing_root"
        private const val ESTIMATED_GEAR = "estimated_gear_enabled"
        private const val RETENTION = "background_retention"
        private const val TAG = "CarCenterSettings"

        private var shared: PreferenceStore? = null

        private fun preferences(context: Context): PreferenceStore =
            shared?.also(PreferenceStore::reloadIdle)
                ?: PreferenceStore(context.getSharedPreferences(FILE, Context.MODE_PRIVATE)).also { shared = it }

        fun launchAtBoot(context: Context): Boolean =
            shared?.state?.takeIf { it.pending != null }?.confirmed?.bootEnabled
                ?: context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(BOOT, false)
    }
}

internal const val PREVIEW_BOOT_ENTRY = "com.ohyooo.my16ada.preview.PreviewBootEntry"


public class PreviewBootReceiver : BroadcastReceiver() {
    public override fun onReceive(context: Context, intent: Intent): Unit {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED || !PreviewSettings.launchAtBoot(context)) return
        try {
            context.startActivity(Intent().setClassName(context, PREVIEW_BOOT_ENTRY)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        } catch (e: RuntimeException) {
            Log.w("CarCenterSettings", "System did not open the app after boot", e)
        }
    }
}
