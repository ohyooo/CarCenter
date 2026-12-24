package com.ohyooo.my16ada.preview.session

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent


public class SessionExpiryReceiver : BroadcastReceiver() {
    public override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION) SessionRepository.deliverExpiry(intent.getStringExtra(TOKEN))
    }

    internal companion object {
        const val ACTION = "com.ohyooo.my16ada.preview.session.BACKGROUND_DEADLINE"
        const val TOKEN = "deadline_token"
    }
}
