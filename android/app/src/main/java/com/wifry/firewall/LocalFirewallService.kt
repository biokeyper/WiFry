package com.wifry.firewall

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.facebook.react.bridge.Arguments
import com.wifry.guard.GuardService
import com.wifry.util.RnEvents
import java.io.FileInputStream
import java.io.IOException

/**
 * Zero-Server On-Device Blackhole Firewall
 *
 * Creates a local TUN interface and routes ONLY the selected blocked apps through it.
 * Every packet from those apps is read and discarded — nothing leaves the device.
 *
 * The service is *declarative*: every start (JS, boot, focus profile boundary, always-on
 * VPN, sticky restart) simply asks it to [ACTION_SYNC] with the effective rule set that
 * [FirewallController] computes from persisted prefs. Re-syncing with an unchanged set is a
 * no-op, so callers never have to worry about tearing the tunnel down by accident.
 */
class LocalFirewallService : VpnService() {

    companion object {
        /** Legacy: manual start with EXTRA_PACKAGES. Still honoured (persists as the manual set). */
        const val ACTION_START = "com.wifry.firewall.START"
        const val ACTION_SYNC = "com.wifry.firewall.SYNC"
        const val ACTION_STOP = "com.wifry.firewall.STOP"
        const val EXTRA_PACKAGES = "EXTRA_PACKAGES"
        const val EXTRA_USER_INITIATED = "EXTRA_USER_INITIATED"
        const val TUN_ADDRESS = "10.222.0.1"
        const val EVENT_STATE = "onFirewallStateChange"

        private const val TAG = "LocalFirewallService"
        private const val CHANNEL_ID = "WiFryFirewallChannel"
        private const val NOTIFICATION_ID = 303
        private const val RETRY_NOTIFICATION_ID = 304
        private const val RESTART_REQUEST_CODE = 303

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var activePackages: Set<String> = emptySet()
            private set
    }

    private var vpnInterface: ParcelFileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // We may have been started with startForegroundService(): promote immediately, before
        // any work, or the system kills the process after 5 s. If the system refuses
        // (ForegroundServiceStartNotAllowedException), bail out cleanly instead of crashing.
        if (!promoteToForeground()) {
            cleanup()
            stopSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_STOP -> {
                stopFirewall()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val targets = intent.getStringArrayListExtra(EXTRA_PACKAGES)
                if (targets != null) FirewallController.setManual(this, targets.isNotEmpty(), targets)
            }
            // ACTION_SYNC, SERVICE_INTERFACE (always-on VPN), null (START_STICKY restart):
            // fall through and recompute from persisted state.
        }

        val effective = FirewallController.effectivePackages(this)
        if (effective.isEmpty()) {
            stopFirewall()
            return START_NOT_STICKY
        }
        // SERVICE_INTERFACE: the system started us as the always-on VPN, so we are the chosen one.
        val mayReplaceOtherVpn = intent?.action == SERVICE_INTERFACE ||
            intent?.getBooleanExtra(EXTRA_USER_INITIATED, false) == true
        return if (establishTunnel(effective, mayReplaceOtherVpn)) START_STICKY else START_NOT_STICKY
    }

    private fun promoteToForeground(): Boolean = try {
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification(activePackages.size))
        true
    } catch (e: Exception) {
        Log.e(TAG, "startForeground rejected by system", e)
        false
    }

    /** Establish (or re-establish) the tunnel for [packages]. Idempotent for an unchanged set. */
    private fun establishTunnel(packages: Set<String>, mayReplaceOtherVpn: Boolean): Boolean {
        if (isRunning && vpnInterface != null && packages == activePackages) {
            refreshNotification(packages.size)
            return true
        }

        if (!isRunning) {
            when (FirewallController.checkVpnReadiness(this, mayReplaceOtherVpn)) {
                FirewallController.VpnReadiness.READY -> Unit
                FirewallController.VpnReadiness.NO_CONSENT -> {
                    giveUp("VPN permission was removed.")
                    return false
                }
                FirewallController.VpnReadiness.OTHER_VPN_ACTIVE -> {
                    giveUp("Another VPN is active.")
                    return false
                }
            }
        }

        val builder = Builder()
            .setSession("WiFry Blackhole")
            .addAddress(TUN_ADDRESS, 32)
            .addRoute("0.0.0.0", 0)
        try {
            // Sink IPv6 as well so blocked apps can't leak over v6.
            builder.addAddress("fd00:5757:1f:ac::1", 128)
            builder.addRoute("::", 0)
        } catch (e: Exception) {
            Log.d(TAG, "IPv6 sink unavailable: ${e.message}")
        }

        var count = 0
        for (pkg in packages) {
            try {
                builder.addAllowedApplication(pkg)
                count++
            } catch (e: PackageManager.NameNotFoundException) {
                // App uninstalled — skip silently
            }
        }
        if (count == 0) {
            stopFirewall()
            return false
        }

        val newIface = try {
            builder.establish()
        } catch (e: Exception) {
            Log.w(TAG, "establish() threw", e)
            null
        }
        if (newIface == null) {
            handleEstablishFailure()
            return false
        }

        // Swap interfaces new→old so blocked apps never get a window of connectivity.
        val old = vpnInterface
        vpnInterface = newIface
        activePackages = packages
        isRunning = true
        startPacketSink(newIface)
        GuardService.start(this)
        try { old?.close() } catch (ignored: Exception) {}

        refreshNotification(count)
        getSystemService(NotificationManager::class.java).cancel(RETRY_NOTIFICATION_ID)
        FirewallController.recordEffectiveState(this, true, packages)
        emitState()
        return true
    }

    /**
     * Only the user can resolve this. Clear the manual flag so the UI honestly shows PAUSED,
     * and stop retrying in the background.
     */
    private fun giveUp(reason: String) {
        Log.w(TAG, "firewall switched off: $reason")
        FirewallController.setManual(this, false, null)
        FirewallWatchdogReceiver.cancel(this)
        showPausedNotification("$reason Open WiFry and switch the Firewall Tunnel on again.")
        stopFirewall()
    }

    /** The system refused although we are allowed to: keep the rules, the watchdog retries. */
    private fun handleEstablishFailure() {
        Log.w(TAG, "establish() failed — the watchdog will retry")
        showPausedNotification("The tunnel could not start. WiFry will keep trying; open the app to retry now.")
        stopFirewall()
    }

    private fun startPacketSink(iface: ParcelFileDescriptor) {
        Thread({
            val input = FileInputStream(iface.fileDescriptor)
            val buffer = ByteArray(32767)
            try {
                while (true) {
                    if (input.read(buffer) <= 0) break
                }
            } catch (ignored: IOException) {
                // Interface closed
            }
        }, "WiFry-PacketSink").start()
    }

    private fun cleanup() {
        isRunning = false
        activePackages = emptySet()
        try { vpnInterface?.close() } catch (ignored: Exception) {}
        vpnInterface = null
    }

    private fun stopFirewall() {
        cleanup()
        GuardService.stopIfUnused(this)
        FirewallController.recordEffectiveState(this, false, emptySet())
        emitState()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        // User disconnected via system settings or another VPN took over.
        Log.w(TAG, "VPN revoked")
        // Don't let the watchdog undo what the user just did (matters for focus profile rules).
        FirewallController.setManual(this, false, null)
        FirewallWatchdogReceiver.cancel(this)
        stopFirewall()
        super.onRevoke()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Some OEMs kill the process when the task is swiped away. Schedule a resync;
        // if the service survived, the resync is a harmless no-op.
        if (FirewallController.effectivePackages(this).isNotEmpty()) {
            val restart = Intent(applicationContext, LocalFirewallService::class.java)
                .setAction(ACTION_SYNC)
            val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                PendingIntent.getForegroundService(applicationContext, RESTART_REQUEST_CODE, restart, piFlags)
            else
                PendingIntent.getService(applicationContext, RESTART_REQUEST_CODE, restart, piFlags)
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val at = SystemClock.elapsedRealtime() + 1500L
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && am.canScheduleExactAlarms()) {
                    am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
                }
            } catch (e: Exception) {
                Log.w(TAG, "restart alarm failed", e)
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        cleanup()
        FirewallController.recordEffectiveState(this, false, emptySet())
        emitState()
        super.onDestroy()
    }

    // ── Notifications ────────────────────────────────────────────────────────

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "WiFry Firewall", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun launchAppPendingIntent(): PendingIntent? {
        val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return null
        return PendingIntent.getActivity(
            this, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildNotification(count: Int): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (count > 0) "WiFry Firewall Active" else "WiFry Firewall starting…")
            .setContentText(
                if (count > 0) "Isolating $count app(s) from the internet"
                else "Establishing local blackhole tunnel"
            )
            .setSmallIcon(android.R.drawable.ic_lock_power_off)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        launchAppPendingIntent()?.let { builder.setContentIntent(it) }
        return builder.build()
    }

    private fun refreshNotification(count: Int) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(count))
    }

    private fun showPausedNotification(message: String) {
        createNotificationChannel()
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("WiFry Firewall paused")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setSmallIcon(android.R.drawable.ic_lock_power_off)
            .setAutoCancel(true)
        launchAppPendingIntent()?.let { builder.setContentIntent(it) }
        getSystemService(NotificationManager::class.java).notify(RETRY_NOTIFICATION_ID, builder.build())
    }

    private fun emitState() {
        val map = Arguments.createMap().apply {
            putBoolean("running", isRunning)
            putInt("count", activePackages.size)
            putBoolean("manualEnabled", FirewallController.isManualEnabled(this@LocalFirewallService))
        }
        RnEvents.emit(this, EVENT_STATE, map)
    }
}
