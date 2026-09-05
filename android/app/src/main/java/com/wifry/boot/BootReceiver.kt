package com.wifry.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.wifry.alarm.NetworkWatcherService
import com.wifry.firewall.LocalFirewallService
import com.wifry.focus.FocusProfileModule

/**
 * Automatically restores active Firewall Tunnel, Network Sentinel, and Focus Profile
 * schedules on device boot or application update — unless explicitly toggled off by the user.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val bootAction = intent.action
        if (bootAction == Intent.ACTION_BOOT_COMPLETED || bootAction == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val prefs = context.getSharedPreferences("wifry_prefs", Context.MODE_PRIVATE)

            // 1. Restore Firewall Tunnel if enabled by user
            val firewallEnabled = prefs.getBoolean("firewall_enabled", false)
            val blockedPackagesSet = prefs.getStringSet("blocked_packages", emptySet()) ?: emptySet()
            if (firewallEnabled && blockedPackagesSet.isNotEmpty()) {
                val firewallIntent = Intent(context, LocalFirewallService::class.java).apply {
                    setAction(LocalFirewallService.ACTION_START)
                    putStringArrayListExtra(LocalFirewallService.EXTRA_PACKAGES, ArrayList(blockedPackagesSet))
                }
                try {
                    ContextCompat.startForegroundService(context, firewallIntent)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            // 2. Restore Network Sentinel Alarm Engine if enabled by user
            val sentinelEnabled = prefs.getBoolean("sentinel_enabled", false)
            if (sentinelEnabled) {
                val watcherIntent = Intent(context, NetworkWatcherService::class.java).apply {
                    setAction(NetworkWatcherService.ACTION_START)
                    putExtra(NetworkWatcherService.EXTRA_LOST, prefs.getBoolean("sentinel_alert_lost", true))
                    putExtra(NetworkWatcherService.EXTRA_RESTORED, prefs.getBoolean("sentinel_alert_restored", true))
                    putExtra(NetworkWatcherService.EXTRA_SOUND_LOST, prefs.getString("sentinel_sound_lost", null))
                    putExtra(NetworkWatcherService.EXTRA_SOUND_RESTORED, prefs.getString("sentinel_sound_restored", null))
                    putExtra(NetworkWatcherService.EXTRA_DEBOUNCE, prefs.getLong("sentinel_debounce", 3500L))
                }
                try {
                    ContextCompat.startForegroundService(context, watcherIntent)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }

            // 3. Re-schedule Focus Profile AlarmManager triggers
            FocusProfileModule.rescheduleAll(context)
        }
    }
}

