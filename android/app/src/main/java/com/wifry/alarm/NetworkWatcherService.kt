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
import com.facebook.react.ReactApplication
import com.facebook.react.bridge.Arguments
import com.facebook.react.modules.core.DeviceEventManagerModule
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Background Network Guardian / Sentinel Service.
 * Monitors Wi-Fi and cellular internet transitions in real-time and triggers
 * high-priority alarms with lockscreen overlay & notification shade DISMISS / SNOOZE controls.
 *
 * Automatically persists active status & config in SharedPreferences to maintain
 * continuous sentinel protection across app kills and reboots — unless explicitly toggled off by the user.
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

    // Config options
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

        private const val PREFS_NAME = "wifry_prefs"
        private const val KEY_SENTINEL_ENABLED = "sentinel_enabled"
        private const val KEY_ALERT_LOST = "sentinel_alert_lost"
        private const val KEY_ALERT_RESTORED = "sentinel_alert_restored"
        private const val KEY_SOUND_LOST = "sentinel_sound_lost"
        private const val KEY_SOUND_RESTORED = "sentinel_sound_restored"
        private const val KEY_DEBOUNCE = "sentinel_debounce"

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
            PowerManager.PARTIAL_WAKE_LOCK,
            "WiFry::SentinelLock"
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        when (intent?.action) {
            ACTION_START -> {
                applyConfig(intent)
                saveConfigToPrefs(enabled = true)
                startForeground(NOTIFICATION_ID, buildOngoingNotification())
                registerNetworkListener()
                return START_STICKY
            }
            ACTION_UPDATE_CONFIG -> {
                applyConfig(intent)
                saveConfigToPrefs(enabled = true)
                return START_STICKY
            }
            ACTION_DISMISS -> {
                dismissAlarm()
                return START_STICKY
            }
            ACTION_SNOOZE -> {
                snoozeAlarm()
                return START_STICKY
            }
            ACTION_STOP -> {
                saveConfigToPrefs(enabled = false)
                stopWatcher()
                return START_NOT_STICKY
            }
        }

        // Handle null intent (system restart) or unspecified action
        val sentinelEnabled = prefs.getBoolean(KEY_SENTINEL_ENABLED, false)
        if (sentinelEnabled) {
            loadConfigFromPrefs()
            startForeground(NOTIFICATION_ID, buildOngoingNotification())
            registerNetworkListener()
            return START_STICKY
        } else {
            stopWatcher()
            return START_NOT_STICKY
        }
    }

    private fun applyConfig(intent: Intent) {
        alertOnLost = intent.getBooleanExtra(EXTRA_LOST, alertOnLost)
        alertOnRestored = intent.getBooleanExtra(EXTRA_RESTORED, alertOnRestored)
        soundLostUri = intent.getStringExtra(EXTRA_SOUND_LOST) ?: soundLostUri
        soundRestoredUri = intent.getStringExtra(EXTRA_SOUND_RESTORED) ?: soundRestoredUri
        debounceDelayMs = intent.getLongExtra(EXTRA_DEBOUNCE, debounceDelayMs)
    }

    private fun saveConfigToPrefs(enabled: Boolean) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_SENTINEL_ENABLED, enabled)
            .putBoolean(KEY_ALERT_LOST, alertOnLost)
            .putBoolean(KEY_ALERT_RESTORED, alertOnRestored)
            .putString(KEY_SOUND_LOST, soundLostUri)
            .putString(KEY_SOUND_RESTORED, soundRestoredUri)
            .putLong(KEY_DEBOUNCE, debounceDelayMs)
            .apply()
    }

    private fun loadConfigFromPrefs() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        alertOnLost = prefs.getBoolean(KEY_ALERT_LOST, true)
        alertOnRestored = prefs.getBoolean(KEY_ALERT_RESTORED, true)
        soundLostUri = prefs.getString(KEY_SOUND_LOST, null)
        soundRestoredUri = prefs.getString(KEY_SOUND_RESTORED, null)
        debounceDelayMs = prefs.getLong(KEY_DEBOUNCE, 3500L)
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
        try {
            connectivityManager.registerNetworkCallback(request, networkCallback!!)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun scheduleVerification(reportedState: Boolean) {
        // Release any held WakeLock before re-acquiring to avoid accumulation
        if (wakeLock?.isHeld == true) wakeLock?.release()
        // Keep CPU awake during verification delay even in Doze mode
        wakeLock?.acquire(debounceDelayMs + 5000L)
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
            emitConnectionEvent("onConnectionStateChange", connectedNow)
            return
        }
        if (isCurrentlyConnected && !connectedNow) {
            isCurrentlyConnected = false
            emitConnectionEvent("onConnectionLost", false)
            if (alertOnLost) triggerSiren("Internet Connection Lost", soundLostUri)
        } else if (!isCurrentlyConnected && connectedNow) {
            isCurrentlyConnected = true
            emitConnectionEvent("onConnectionRestored", true)
            if (alertOnRestored) triggerSiren("Internet Connection Restored", soundRestoredUri)
        }
    }

    /**
     * Emit a named event to the React Native JS layer so UI can react in real-time.
     * Safe to call even if the RN runtime is not attached (e.g. app is killed).
     */
    private fun emitConnectionEvent(eventName: String, connected: Boolean) {
        try {
            val reactApp = application as? ReactApplication ?: return
            val catalystInstance = reactApp.reactHost
                ?.currentReactContext
                ?.catalystInstance ?: return
            if (!catalystInstance.isDestroyed) {
                val params = Arguments.createMap().apply {
                    putBoolean("connected", connected)
                }
                reactApp.reactHost
                    ?.currentReactContext
                    ?.getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
                    ?.emit(eventName, params)
            }
        } catch (ignored: Exception) {
            // RN runtime not available; ignore silently
        }
    }

    private fun triggerSiren(title: String, customSound: String?) {
        wakeLock?.acquire(10 * 60 * 1000L)
        startAudio(customSound)
        startVibration()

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

        try {
            startActivity(overlayIntent)
        } catch (e: Exception) {
            e.printStackTrace()
        }

        handler.removeCallbacks(autoTimeoutRunnable)
        handler.postDelayed(autoTimeoutRunnable, 3 * 60 * 1000L)
    }

    private fun dismissAlarm() {
        handler.removeCallbacks(autoTimeoutRunnable)
        handler.removeCallbacks(snoozeRunnable)
        stopAlarmAndVibration()

        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(NOTIFICATION_ID, buildOngoingNotification())
    }

    private fun snoozeAlarm() {
        handler.removeCallbacks(autoTimeoutRunnable)
        stopAlarmAndVibration()

        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val snoozedNotif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("WiFry Sentinel — Snoozed")
            .setContentText("Alarm snoozed for 5 minutes. Re-checking network state soon…")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setOngoing(true)
            .build()
        notificationManager.notify(NOTIFICATION_ID, snoozedNotif)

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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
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

    override fun onTaskRemoved(rootIntent: Intent?) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val sentinelEnabled = prefs.getBoolean(KEY_SENTINEL_ENABLED, false)

        if (sentinelEnabled) {
            val restartIntent = Intent(applicationContext, NetworkWatcherService::class.java).apply {
                action = ACTION_START
            }
            val pendingIntent = PendingIntent.getService(
                applicationContext,
                404,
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
