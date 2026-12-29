package com.wifry.firewall

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.wifry.guard.GuardService

/**
 * Periodic safety net for [GuardService], for phones that also suppress sticky
 * restarts. Armed by [FirewallController.sync] while there is something to block; each
 * firing resyncs, which re-arms it (or cancels it once nothing needs blocking).
 */
class FirewallWatchdogReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "FirewallWatchdog"
        private const val REQUEST_CODE = 305

        private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, REQUEST_CODE, Intent(context, FirewallWatchdogReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        fun arm(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            try {
                am.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + AlarmManager.INTERVAL_FIFTEEN_MINUTES,
                    pendingIntent(context)
                )
            } catch (e: Exception) {
                Log.w(TAG, "watchdog not armed", e)
            }
        }

        fun cancel(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.cancel(pendingIntent(context))
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        FirewallController.sync(context)
    }
}
