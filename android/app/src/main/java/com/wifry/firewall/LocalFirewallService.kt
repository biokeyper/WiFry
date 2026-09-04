package com.wifry.firewall

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import java.io.FileInputStream
import java.io.IOException

/**
 * Zero-Server On-Device Blackhole Firewall
 *
 * Creates a local virtual TUN interface (10.222.0.1/32) and routes ONLY the
 * selected blocked apps through it. All packets from those apps are read and
 * silently discarded — they never reach the internet or any external server.
 * All unblocked apps continue to use normal Wi-Fi / Mobile Data unaffected.
 *
 * This is a novel on-device implementation with NO third-party VPN servers.
 */
class LocalFirewallService : VpnService() {

    private var vpnInterface: ParcelFileDescriptor? = null
    private var isRunning = false
    private var sinkThread: Thread? = null

    companion object {
        const val ACTION_START = "com.wifry.firewall.START"
        const val ACTION_STOP = "com.wifry.firewall.STOP"
        const val EXTRA_PACKAGES = "EXTRA_PACKAGES"
        private const val CHANNEL_ID = "WiFryFirewallChannel"
        private const val NOTIFICATION_ID = 303
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val targets = intent.getStringArrayListExtra(EXTRA_PACKAGES) ?: arrayListOf()
                startFirewall(targets)
            }
            ACTION_STOP -> stopFirewall()
        }
        return START_NOT_STICKY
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
            // Dummy loopback address — no traffic leaves the device
            .addAddress("10.222.0.1", 32)
            // Sink all IPv4 traffic from allowed apps
            .addRoute("0.0.0.0", 0)
            // Sink all IPv6 traffic from allowed apps
            .addRoute("::", 0)

        // addAllowedApplication routes ONLY these apps through our sinkhole VPN.
        // All other apps bypass the VPN and use their normal network connection.
        var count = 0
        for (pkg in packages) {
            try {
                builder.addAllowedApplication(pkg)
                count++
            } catch (e: PackageManager.NameNotFoundException) {
                // App was uninstalled — skip silently
            }
        }

        if (count == 0) {
            stopFirewall()
            return
        }

        vpnInterface = builder.establish()
        isRunning = true
        startPacketSink()
    }

    /**
     * Lightweight background thread that reads packets arriving from blocked apps
     * and discards them immediately — acting as a black hole (null router).
     */
    private fun startPacketSink() {
        sinkThread = Thread {
            val fd = vpnInterface?.fileDescriptor ?: return@Thread
            val input = FileInputStream(fd)
            val sinkBuffer = ByteArray(32767)
            try {
                while (isRunning) {
                    val read = input.read(sinkBuffer)
                    if (read <= 0) break
                    // Packets are read and discarded — never forwarded
                }
            } catch (ignored: IOException) {
                // Interface was closed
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
