package com.wifry.guard

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import com.wifry.alarm.NetworkWatcherService
import com.wifry.firewall.FirewallController
import com.wifry.firewall.LocalFirewallService

/**
 * Brings the firewall and the Network Sentinel back after the process is killed (low memory,
 * OEM battery managers). It runs as long as either of them does.
 *
 * Neither can rely on its own START_STICKY restart:
 *  • [LocalFirewallService]: when the process is killed the TUN interface disappears first, and
 *    the system reacts by unbinding the VPN service. If that happens before the process death is
 *    handled, the service is detached from the process and is usually never restarted.
 *  • [NetworkWatcherService]: Android quadruples a service's restart delay each time it is killed
 *    again within a minute, so it can stay down for many minutes.
 */
class GuardService : Service() {

    companion object {
        private const val TAG = "GuardService"

        /**
         * Call when the firewall or the Sentinel has come up. Always starts a fresh instance,
         * because only a new service record resets the growing restart delay.
         */
        fun start(context: Context) {
            stop(context)
            try {
                context.startService(Intent(context, GuardService::class.java))
            } catch (e: Exception) {
                // Not fatal: the services' own sticky restarts and the firewall watchdog remain.
                Log.w(TAG, "guard not started", e)
            }
        }

        /** Call when the firewall or the Sentinel has stopped. */
        fun stopIfUnused(context: Context) {
            if (!LocalFirewallService.isRunning && !NetworkWatcherService.isRunning) stop(context)
        }

        private fun stop(context: Context) {
            context.stopService(Intent(context, GuardService::class.java))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null) return START_STICKY

        // Null intent: the system restarted us after the process was killed.
        val restoreFirewall = FirewallController.effectivePackages(this).isNotEmpty()
        val restoreSentinel = NetworkWatcherService.isEnabled(this)
        if (!restoreFirewall && !restoreSentinel) {
            stopSelf()
            return START_NOT_STICKY
        }
        Log.i(TAG, "process was restarted — restoring firewall=$restoreFirewall sentinel=$restoreSentinel")
        if (restoreFirewall) FirewallController.sync(this)
        if (restoreSentinel) NetworkWatcherService.restore(this)
        return START_STICKY
    }
}
