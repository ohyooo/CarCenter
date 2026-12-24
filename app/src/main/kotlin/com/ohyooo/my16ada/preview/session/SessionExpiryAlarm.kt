package com.ohyooo.my16ada.preview.session

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.UUID

internal class SessionExpiryAlarm(private val context: Context) {
    private val alarmManager by lazy { context.getSystemService(Context.ALARM_SERVICE) as AlarmManager }
    private var alarm: PendingIntent? = null
    private var alarmToken: String? = null
    private var alarmDeadline: Long? = null

    fun schedule(deadline: Long) {
        if (alarmDeadline == deadline) return
        cancel()
        val token = UUID.randomUUID().toString()
        val intent = Intent(context, SessionExpiryReceiver::class.java)
            .setAction(SessionExpiryReceiver.ACTION)
            .putExtra(SessionExpiryReceiver.TOKEN, token)
        val flags = PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_CANCEL_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        try {
            val notification = PendingIntent.getBroadcast(context, 0, intent, flags)
            alarm = notification
            alarmToken = token
            alarmDeadline = deadline
            alarmManager.set(AlarmManager.ELAPSED_REALTIME, deadline, notification)
        } catch (e: RuntimeException) {
            cancel()
            android.util.Log.w("SessionRepository", "Background deadline alarm unavailable; retaining active timer", e)
        }
    }

    fun cancel() {
        alarmToken = null
        alarmDeadline = null
        val notification = alarm ?: return
        alarm = null
        try {
            alarmManager.cancel(notification)
        } catch (e: RuntimeException) {
            android.util.Log.w("SessionRepository", "Background deadline alarm cancellation failed", e)
        } finally {
            notification.cancel()
        }
    }

    fun consume(token: String?): Boolean {
        if (token == null || token != alarmToken) return false
        cancel()
        return true
    }
}
