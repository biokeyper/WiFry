package com.wifry.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.wifry.alarm.NetworkWatcherService
import com.wifry.firewall.FirewallController
import com.wifry.focus.FocusProfileModule

/**
 * Restores the Firewall Tunnel, Network Sentinel, and Focus Profile schedules on device
 * boot or app update — unless the user explicitly toggled them off.
 *
 * Note: several OEM ROMs (MIUI, ColorOS, FunTouch, One UI) suppress BOOT_COMPLETED for
 * apps that are not whitelisted in their "auto-start" manager. As a second line of
 * defence, the JS layer calls FirewallModule.syncFirewall() on every app launch/foreground,
 * and users can enable Android's "Always-on VPN" for a system-driven restart.
 */
class BootReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "BootReceiver"
        private val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
        )
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        val prefs = context.getSharedPreferences("wifry_prefs", Context.MODE_PRIVATE)

        // 1. Firewall Tunnel — recomputed from manual rules + any focus profile active right now
        try {
            FirewallController.sync(context)
        } catch (e: Exception) {
            Log.w(TAG, "firewall restore failed", e)
        }

        // 2. Network Sentinel Alarm Engine
        if (prefs.getBoolean("sentinel_enabled", false)) {
            val watcherIntent = Intent(context, NetworkWatcherService::class.java).apply {
                action = NetworkWatcherService.ACTION_START
                putExtra(NetworkWatcherService.EXTRA_LOST, prefs.getBoolean("sentinel_alert_lost", true))
                putExtra(NetworkWatcherService.EXTRA_RESTORED, prefs.getBoolean("sentinel_alert_restored", true))
                putExtra(NetworkWatcherService.EXTRA_SOUND_LOST, prefs.getString("sentinel_sound_lost", null))
                putExtra(NetworkWatcherService.EXTRA_SOUND_RESTORED, prefs.getString("sentinel_sound_restored", null))
                putExtra(NetworkWatcherService.EXTRA_DEBOUNCE, prefs.getLong("sentinel_debounce", 3500L))
            }
            try {
                ContextCompat.startForegroundService(context, watcherIntent)
            } catch (e: Exception) {
                Log.w(TAG, "sentinel restore failed", e)
            }
        }

        // 3. Re-schedule Focus Profile AlarmManager triggers
        FocusProfileModule.rescheduleAll(context)
    }
}
