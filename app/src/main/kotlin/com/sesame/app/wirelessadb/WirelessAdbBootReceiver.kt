package com.sesame.app.wirelessadb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Re-arms Wireless ADB after reboot. Direct-boot aware so it can run at
 * LOCKED_BOOT_COMPLETED (before first unlock); desired state lives in
 * device-protected storage for exactly this. Does nothing when OFF.
 */
class WirelessAdbBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED ->
                WirelessAdbController.startWatchdogIfDesired(context)
        }
    }
}
