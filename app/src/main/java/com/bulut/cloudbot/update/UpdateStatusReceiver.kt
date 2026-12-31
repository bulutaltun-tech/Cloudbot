package com.bulut.cloudbot.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.bulut.cloudbot.CloudBotApplication

class UpdateStatusReceiver : BroadcastReceiver() {
    companion object { const val ACTION = "com.bulut.cloudbot.UPDATE_STATUS" }
    override fun onReceive(context: Context,intent: Intent) {
        (context.applicationContext as CloudBotApplication).updates.receiveStatus(intent)
    }
}
