package com.wifry.alarm

import android.app.*
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.*
import android.os.*
import androidx.core.app.NotificationCompat
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Background Network Guardian / Sentinel Service.
 * Monitors Wi-Fi and cellular internet transitions in real-time and triggers
 * high-priority alarms with lockscreen overlay & notification shade DISMISS / SNOOZE controls.
 */
class NetworkWatcherService : Service() {

    private lateinit var connectivityManager: ConnectivityManager
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val handler = Handler(Looper.getMainLooper())

    private var isCurrentlyConnected = true
    private var isInitialized = false

    // Config options (settable from RN)
    private var alertOnLost = true
    private var alertOnRestored = true
    private var soundLostUri: String? = null
    private var soundRestoredUri: String? = null
    private var debounceDelayMs = 3500L

    // Snooze & timeout handlers
    private val snoozeRunnable = Runnable {
        scheduleVerification(isCurrentlyConnected)
    }

    private val autoTimeoutRunnable = Runnable {
        stopAlarmAndVibration()
    }

    companion object {
        const val ACTION_START = "com.wifry.alarm.START"
        const val ACTION_STOP = "com.wifry.alarm.STOP"
        const val ACTION_DISMISS = "com.wifry.alarm.DISMISS"
        const val ACTION_SNOOZE = "com.wifry.alarm.SNOOZE"
        const val ACTION_UPDATE_CONFIG = "com.wifry.alarm.UPDATE_CONFIG"
        const val EXTRA_LOST = "EXTRA_LOST"
        const val EXTRA_RESTORED = "EXTRA_RESTORED"
        const val EXTRA_SOUND_LOST = "EXTRA_SOUND_LOST"
        const val EXTRA_SOUND_RESTORED = "EXTRA_SOUND_RESTORED"
        const val EXTRA_DEBOUNCE = "EXTRA_DEBOUNCE"
        private const val CHANNEL_ID = "WiFrySentinelChannel"
        private const val CHANNEL_ID_ALARM = "WiFryAlarmChannel"
        private const val NOTIFICATION_ID = 404
        private const val SNOOZE_DURATION_MS = 5 * 60 * 1000L // 5 minutes
    }

    override fun onCreate() {
        super.onCreate()
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "WiFry::SentinelLock"
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                applyConfig(intent)
                startForeground(NOTIFICATION_ID, buildOngoingNotification())
                registerNetworkListener()
            }
            ACTION_UPDATE_CONFIG -> applyConfig(intent)
            ACTION_DISMISS -> dismissAlarm()
            ACTION_SNOOZE -> snoozeAlarm()
            ACTION_STOP -> stopWatcher()
        }
        return START_STICKY
    }

    private fun applyConfig(intent: Intent) {
        alertOnLost = intent.getBooleanExtra(EXTRA_LOST, alertOnLost)
        alertOnRestored = intent.getBooleanExtra(EXTRA_RESTORED, alertOnRestored)
        soundLostUri = intent.getStringExtra(EXTRA_SOUND_LOST) ?: soundLostUri
        soundRestoredUri = intent.getStringExtra(EXTRA_SOUND_RESTORED) ?: soundRestoredUri
        debounceDelayMs = intent.getLongExtra(EXTRA_DEBOUNCE, debounceDelayMs)
    }

    private fun registerNetworkListener() {
        if (networkCallback != null) return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val caps = connectivityManager.getNetworkCapabilities(network)
                val isCaptive = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true
                if (!isCaptive) scheduleVerification(true)
            }
            override fun onLost(network: Network) {
                scheduleVerification(false)
            }
        }
        connectivityManager.registerNetworkCallback(request, networkCallback!!)
    }

    private fun scheduleVerification(reportedState: Boolean) {
        handler.removeCallbacks(snoozeRunnable)
        handler.postDelayed({
            Thread {
                val actuallyReachable = verifySocketReachability()
                handler.post { processTransition(actuallyReachable) }
            }.start()
        }, debounceDelayMs)
    }

    private fun verifySocketReachability(): Boolean {
        return try {
            val socket = Socket()
            socket.connect(InetSocketAddress("1.1.1.1", 53), 1500)
            socket.close()
            true
        } catch (e: IOException) {
            false
        }
    }

    private fun processTransition(connectedNow: Boolean) {
        if (!isInitialized) {
            isCurrentlyConnected = connectedNow
            isInitialized = true
            return
        }
        if (isCurrentlyConnected && !connectedNow) {
            isCurrentlyConnected = false
            if (alertOnLost) triggerSiren("Internet Connection Lost", soundLostUri)
        } else if (!isCurrentlyConnected && connectedNow) {
            isCurrentlyConnected = true
            if (alertOnRestored) triggerSiren("Internet Connection Restored", soundRestoredUri)
        }
    }

    private fun triggerSiren(title: String, customSound: String?) {
        wakeLock?.acquire(10 * 60 * 1000L)
        startAudio(customSound)
        startVibration()

        // 1. Post High Importance Notification with DISMISS & SNOOZE actions in notification shade
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val alarmChannel = NotificationChannel(
                CHANNEL_ID_ALARM,
                "WiFry Connection Alarms",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "High priority network drop and restore alerts with sound"
                setBypassDnd(true)
            }
            notificationManager.createNotificationChannel(alarmChannel)
        }

        val dismissIntent = Intent(this, NetworkWatcherService::class.java).apply {
            action = ACTION_DISMISS
        }
        val dismissPendingIntent = PendingIntent.getService(
            this, 0, dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeIntent = Intent(this, NetworkWatcherService::class.java).apply {
            action = ACTION_SNOOZE
        }
        val snoozePendingIntent = PendingIntent.getService(
            this, 1, snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val overlayIntent = Intent(this, AlarmDismissActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("ALARM_TITLE", title)
        }
        val fullScreenPendingIntent = PendingIntent.getActivity(
            this, 2, overlayIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val alarmNotification = NotificationCompat.Builder(this, CHANNEL_ID_ALARM)
            .setContentTitle("⚠️ " + title)
            .setContentText("Tap DISMISS or SNOOZE (5 Min) to silence alarm")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "DISMISS", dismissPendingIntent)
            .addAction(android.R.drawable.ic_menu_recent_history, "SNOOZE (5 MIN)", snoozePendingIntent)
            .build()

        notificationManager.notify(NOTIFICATION_ID, alarmNotification)

        // 2. Launch full-screen dismiss overlay over lockscreen
        try {
            startActivity(overlayIntent)
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // 3. Safety auto-timeout (3 minutes max audio ringing if left unattended)
        handler.removeCallbacks(autoTimeoutRunnable)
        handler.postDelayed(autoTimeoutRunnable, 3 * 60 * 1000L)
    }

    private fun dismissAlarm() {
        handler.removeCallbacks(autoTimeoutRunnable)
        handler.removeCallbacks(snoozeRunnable)
        stopAlarmAndVibration()

        // Restore ongoing background notification
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(NOTIFICATION_ID, buildOngoingNotification())
    }

    private fun snoozeAlarm() {
        handler.removeCallbacks(autoTimeoutRunnable)
        stopAlarmAndVibration()

        // Post snoozed status notification
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val snoozedNotif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("WiFry Sentinel — Snoozed")
            .setContentText("Alarm snoozed for 5 minutes. Re-checking network state soon…")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setOngoing(true)
            .build()
        notificationManager.notify(NOTIFICATION_ID, snoozedNotif)

        // Schedule snooze re-check in 5 minutes
        handler.removeCallbacks(snoozeRunnable)
        handler.postDelayed(snoozeRunnable, SNOOZE_DURATION_MS)
    }

    private fun startAudio(uriString: String?) {
        stopAudio()
        try {
            val uri = if (!uriString.isNullOrEmpty()) android.net.Uri.parse(uriString)
                       else RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            mediaPlayer = MediaPlayer().apply {
                setDataSource(applicationContext, uri)
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .setFlags(AudioAttributes.FLAG_AUDIBILITY_ENFORCED)
                        .build()
                )
                isLooping = true
                prepare()
                start()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun startVibration() {
        val pattern = longArrayOf(0, 1000, 500, 1000, 500, 1000)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
        } else {
            @Suppress("DEPRECATION")
            vibrator?.vibrate(pattern, 0)
        }
    }

    private fun stopAlarmAndVibration() {
        stopAudio()
        vibrator?.cancel()
        if (wakeLock?.isHeld == true) wakeLock?.release()
    }

    private fun stopAudio() {
        mediaPlayer?.let {
            if (it.isPlaying) it.stop()
            it.reset()
            it.release()
        }
        mediaPlayer = null
    }

    private fun stopWatcher() {
        handler.removeCallbacks(autoTimeoutRunnable)
        handler.removeCallbacks(snoozeRunnable)
        stopAlarmAndVibration()
        networkCallback?.let {
            try { connectivityManager.unregisterNetworkCallback(it) } catch (ignored: Exception) {}
        }
        networkCallback = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildOngoingNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "WiFry Sentinel", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("WiFry Sentinel Active")
            .setContentText("Monitoring network transitions in real-time…")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        stopWatcher()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
