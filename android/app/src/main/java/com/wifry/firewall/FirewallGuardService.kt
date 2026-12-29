package com.wifry.firewall

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log

/**
 * Brings the tunnel back after the process is killed (low memory, OEM battery managers).
 *
 * [LocalFirewallService] can't rely on START_STICKY for this. When its process is killed the
 * TUN interface disappears first, and the system reacts by unbinding the VPN service. If that
 * happens before the process death is handled, the service is detached from the process and
 * is usually never scheduled for restart. This service has no such binding, so its sticky
 * restart works; it lives exactly as long as the tunnel should be up.
 */
class FirewallGuardService : Service() {

    companion object {
        private const val TAG = "FirewallGuardService"

        fun start(context: Context) {
            try {
                context.startService(Intent(context, FirewallGuardService::class.java))
            } catch (e: Exception) {
                // Not fatal: FirewallWatchdogReceiver still checks periodically.
                Log.w(TAG, "guard not started", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FirewallGuardService::class.java))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null) return START_STICKY

        // Null intent: the system restarted us after the process was killed.
        if (FirewallController.effectivePackages(this).isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }
        Log.i(TAG, "process was restarted — resyncing the firewall")
        FirewallController.sync(this)
        return START_STICKY
    }
}
