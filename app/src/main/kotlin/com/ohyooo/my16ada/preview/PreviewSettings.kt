package com.ohyooo.my16ada.preview

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
    private val changed: (saveFailed: Boolean) -> Unit,
    private val finish: () -> Unit,
) {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val writes = Executors.newSingleThreadExecutor()
    private val expiry = Runnable { scheduleBackgroundExit() }
    private var closed = false
    private var enteredBackgroundAt: Long? = null
    var saving = false
        private set
    var bootEnabled = prefs.getBoolean(BOOT, false)
        private set
    var rootAllowed = prefs.getBoolean(ROOT, false)
        private set
    var estimatedGearEnabled = prefs.getBoolean(ESTIMATED_GEAR, true)
        private set
    var retention = BackgroundRetention.entries.firstOrNull { it.name == prefs.getString(RETENTION, null) }
        private set

    fun setBoot(value: Boolean) = write(
        change = { putBoolean(BOOT, value) }, restore = { putBoolean(BOOT, bootEnabled) },
        onSaved = { bootEnabled = value },
    )

    fun setRootPreference(value: Boolean) = write(
        change = { putBoolean(ROOT, value) }, restore = { putBoolean(ROOT, rootAllowed) },
        onSaved = { rootAllowed = value },
    )

    fun setEstimatedGear(value: Boolean) = write(
        change = { putBoolean(ESTIMATED_GEAR, value) }, restore = { putBoolean(ESTIMATED_GEAR, estimatedGearEnabled) },
        onSaved = { estimatedGearEnabled = value },
    )

    fun setRetention(value: BackgroundRetention) = write(
        change = { putString(RETENTION, value.name) },
        restore = { if (retention == null) remove(RETENTION) else putString(RETENTION, retention?.name) },
        onSaved = { retention = value },
    )

    @SuppressLint("ApplySharedPref")
    private fun write(change: SharedPreferences.Editor.() -> Unit, restore: SharedPreferences.Editor.() -> Unit,
        onSaved: () -> Unit) {
        if (saving || closed) return
        saving = true
        changed(false)
        writes.execute {
            val saved = try { prefs.edit().apply(change).commit() } catch (e: RuntimeException) {
                Log.w(TAG, "Settings save rejected", e)
                false
            }
            if (!saved) {

                try { prefs.edit().apply(restore).apply() }
                catch (e: RuntimeException) { Log.w(TAG, "Settings restore rejected", e) }
            }
            main.post {
                if (closed) return@post
                if (saved) onSaved()
                saving = false
                changed(!saved)
                scheduleBackgroundExit()
            }
        }
    }

    fun onForeground() {
        enteredBackgroundAt = null
        main.removeCallbacks(expiry)
    }

    fun onBackground() {
        enteredBackgroundAt = SystemClock.elapsedRealtime()
        scheduleBackgroundExit()
    }

    fun backgroundExpired(): Boolean =
        !saving && remainingBackgroundRetentionMillis(retention, enteredBackgroundAt, SystemClock.elapsedRealtime()) == 0L

    private fun scheduleBackgroundExit() {
        main.removeCallbacks(expiry)
        if (saving || closed) return
        val remaining = remainingBackgroundRetentionMillis(retention, enteredBackgroundAt, SystemClock.elapsedRealtime())
            ?: return
        if (remaining == 0L) finish() else main.postDelayed(expiry, remaining)
    }

    fun close() {
        closed = true
        main.removeCallbacks(expiry)
        writes.shutdown()
    }

    companion object {
        private const val FILE = "preview_settings"
        private const val BOOT = "launch_at_boot"
        private const val ROOT = "allow_existing_root"
        private const val ESTIMATED_GEAR = "estimated_gear_enabled"
        private const val RETENTION = "background_retention"
        private const val TAG = "CarCenterSettings"

        fun launchAtBoot(context: Context): Boolean =
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(BOOT, false)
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
