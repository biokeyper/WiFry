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
import androidx.core.app.NotificationCompat
import java.io.FileInputStream
import java.io.IOException
import android.util.Log

/**
 * Zero-Server On-Device Blackhole Firewall
 *
 * Creates a local virtual TUN interface (10.222.0.1/32) and routes ONLY the
 * selected blocked apps through it. All packets from those apps are read and
 * silently discarded — they never reach the internet or any external server.
 * All unblocked apps continue to use normal Wi-Fi / Mobile Data unaffected.
 *
 * Persists firewall rules to SharedPreferences so the tunnel remains active
 * across process kills, recents swipe, and system reboots — unless explicitly toggled off by the user.
 */
class LocalFirewallService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null
    private var isRunning = false
    private var sinkThread: Thread? = null

    companion object {
        const val ACTION_START = "com.wifry.firewall.START"
        const val ACTION_STOP = "com.wifry.firewall.STOP"
        const val EXTRA_PACKAGES = "EXTRA_PACKAGES"

        private const val PREFS_NAME = "wifry_prefs"
        private const val KEY_FIREWALL_ENABLED = "firewall_enabled"
        private const val KEY_BLOCKED_PACKAGES = "blocked_packages"

        private const val CHANNEL_ID = "WiFryFirewallChannel"
        private const val NOTIFICATION_ID = 303
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        when (intent?.action) {
            ACTION_START -> {
                val targets = intent.getStringArrayListExtra(EXTRA_PACKAGES)
                if (targets != null && targets.isNotEmpty()) {
                    prefs.edit()
                        .putBoolean(KEY_FIREWALL_ENABLED, true)
                        .putStringSet(KEY_BLOCKED_PACKAGES, HashSet(targets))
                        .apply()
                    startFirewall(targets)
                    return START_STICKY
                }
            }
            ACTION_STOP -> {
                prefs.edit().putBoolean(KEY_FIREWALL_ENABLED, false).apply()
                stopFirewall()
                return START_NOT_STICKY
            }
        }

        // Handle null intent (system restart) or fall-through start command
        val firewallEnabled = prefs.getBoolean(KEY_FIREWALL_ENABLED, false)
        val savedPackages = prefs.getStringSet(KEY_BLOCKED_PACKAGES, emptySet()) ?: emptySet()

        if (firewallEnabled && savedPackages.isNotEmpty()) {
            startFirewall(ArrayList(savedPackages))
            return START_STICKY
        } else {
            stopFirewall()
            return START_NOT_STICKY
        }
    }

    private fun startFirewall(packages: List<String>) {
        if (packages.isEmpty()) {
            stopFirewall()
            return
        }

        createNotificationChannel()
        startForeground(NOTIFICATION_ID, createNotification(packages.size))

        // Close any existing interface before rebuilding
        vpnInterface?.close()

        val builder = Builder()
            .setSession("WiFry Blackhole")
            .addAddress("10.222.0.1", 32)
            .addRoute("0.0.0.0", 0)
            .addRoute("::", 0)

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
            return
        }

        val iface = builder.establish()
        if (iface == null) {
            // VPN establish() returned null — another VPN is active or permission was revoked.
            // Clear the persisted enabled flag so BootReceiver doesn't retry indefinitely.
            Log.w("LocalFirewallService", "establish() returned null — VPN unavailable")
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_FIREWALL_ENABLED, false).apply()
            showRetryNotification()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        vpnInterface = iface
        isRunning = true
        startPacketSink()
    }

    private fun showRetryNotification() {
        createNotificationChannel()
        // Build a tap-to-retry notification using a PendingIntent that re-triggers the firewall
        val retryIntent = Intent(this, LocalFirewallService::class.java).apply {
            action = ACTION_START
        }
        val retryPending = PendingIntent.getService(
            this, 999, retryIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val nm = getSystemService(NotificationManager::class.java)
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("WiFry Firewall Unavailable")
            .setContentText("Another VPN is active or permission was revoked. Tap to retry.")
            .setSmallIcon(android.R.drawable.ic_lock_power_off)
            .setContentIntent(retryPending)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIFICATION_ID + 1, notif)
    }

    private fun startPacketSink() {
        sinkThread = Thread {
            val fd = vpnInterface?.fileDescriptor ?: return@Thread
            val input = FileInputStream(fd)
            val sinkBuffer = ByteArray(32767)
            try {
                while (isRunning) {
                    val read = input.read(sinkBuffer)
                    if (read <= 0) break
                }
            } catch (ignored: IOException) {
                // Interface closed
            }
        }.apply { start() }
    }

    private fun stopFirewall() {
        isRunning = false
        try {
            vpnInterface?.close()
            vpnInterface = null
            sinkThread?.interrupt()
        } catch (ignored: Exception) {}
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        // Called when user disconnects VPN via system settings
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_FIREWALL_ENABLED, false).apply()
        stopFirewall()
        super.onRevoke()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val firewallEnabled = prefs.getBoolean(KEY_FIREWALL_ENABLED, false)

        if (firewallEnabled) {
            // Schedule an immediate alarm restart if app was swiped from recents
            val restartIntent = Intent(applicationContext, LocalFirewallService::class.java).apply {
                action = ACTION_START
            }
            val pendingIntent = PendingIntent.getService(
                applicationContext,
                303,
                restartIntent,
                PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
            )
            val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarmManager.set(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 1000,
                pendingIntent
            )
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "WiFry Firewall", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun createNotification(count: Int): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("WiFry Firewall Active")
            .setContentText("Isolating $count app(s) from the internet")
            .setSmallIcon(android.R.drawable.ic_lock_power_off)
            .setOngoing(true)
            .build()

    override fun onDestroy() {
        stopFirewall()
        super.onDestroy()
    }
}
