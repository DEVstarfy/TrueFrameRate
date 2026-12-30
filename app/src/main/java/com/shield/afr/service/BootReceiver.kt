package com.shield.afr.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.shield.afr.data.LogStore

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                LogStore.info("Started automatically (${intent.action})")
                AfrService.start(context)
            }
        }
    }
}
