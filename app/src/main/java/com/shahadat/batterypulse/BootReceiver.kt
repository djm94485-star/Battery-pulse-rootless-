package com.shahadat.batterypulse

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts the recorder after boot and after the app is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        CollectorService.start(context)
    }
}
