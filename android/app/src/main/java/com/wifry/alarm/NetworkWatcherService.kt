package com.wifry.alarm

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.facebook.react.bridge.Arguments
import com.wifry.firewall.FirewallController
import com.wifry.guard.GuardService
import com.wifry.util.RnEvents
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Background Network Guardian / Sentinel Service.
 *
 * Monitors internet transitions and raises a full-screen, DND-bypassing alarm with
 * DISMISS / SNOOZE controls both on the lock screen (full-screen intent + overlay
 * activity) and in the notification shade.
 *
 * Design notes:
 *  • The ongoing "Sentinel active" notification (ID 404) and the alarm notification (ID 405)
 *    are *separate*. Android only launches a full-screen intent when a notification is
 *    newly *added*, never on an update — reusing the FGS notification ID (the old behaviour)
 *    meant the lock-screen overlay never appeared, and re-opening the app overwrote the
 *    alarm's DISMISS/SNOOZE actions with the plain ongoing notification.
 *  • Snooze re-rings after 5 minutes if the condition that triggered the alarm still holds,
 *    using AlarmManager so it survives Doze.
 *  • Foreground-service type is `specialUse`: Android 15 forbids BOOT_COMPLETED receivers
 *    from launching `mediaPlayback` services, which broke reboot persistence.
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

    /** Which alarm (lost=true / restored=false) is currently snoozed, if any. */
    private var snoozedIsLost: Boolean? = null

    /** Interruption filter to restore after the siren, when we lifted "Total silence". */
    private var restoreInterruptionFilter: Int? = null

    private val autoTimeoutRunnable = Runnable { autoSilenceAlarm() }

    companion object {
        const val ACTION_START = "com.wifry.alarm.START"
        const val ACTION_STOP = "com.wifry.alarm.STOP"
        const val ACTION_DISMISS = "com.wifry.alarm.DISMISS"
        const val ACTION_SNOOZE = "com.wifry.alarm.SNOOZE"
        const val ACTION_SNOOZE_EXPIRED = "com.wifry.alarm.SNOOZE_EXPIRED"
        const val ACTION_UPDATE_CONFIG = "com.wifry.alarm.UPDATE_CONFIG"
        private const val ACTION_RESTORE = "com.wifry.alarm.RESTORE"

        const val EXTRA_LOST = "EXTRA_LOST"
        const val EXTRA_RESTORED = "EXTRA_RESTORED"
        const val EXTRA_SOUND_LOST = "EXTRA_SOUND_LOST"
        const val EXTRA_SOUND_RESTORED = "EXTRA_SOUND_RESTORED"
        const val EXTRA_DEBOUNCE = "EXTRA_DEBOUNCE"

        const val EVENT_ALARM_STATE = "onAlarmStateChange"

        private const val TAG = "NetworkWatcherService"
        private const val PREFS_NAME = "wifry_prefs"
        private const val KEY_SENTINEL_ENABLED = "sentinel_enabled"
        private const val KEY_ALERT_LOST = "sentinel_alert_lost"
        private const val KEY_ALERT_RESTORED = "sentinel_alert_restored"
        private const val KEY_SOUND_LOST = "sentinel_sound_lost"
        private const val KEY_SOUND_RESTORED = "sentinel_sound_restored"
        private const val KEY_DEBOUNCE = "sentinel_debounce"

        private const val CHANNEL_ID = "WiFrySentinelChannel"
        private const val CHANNEL_ID_ALARM = "WiFryAlarmChannel_v2"
        /** Created only once DND access is granted, so Android records it as DND-bypassing. */
        private const val CHANNEL_ID_ALARM_DND = "WiFryAlarmChannel_dnd"
        private const val LEGACY_CHANNEL_ID_ALARM = "WiFryAlarmChannel"
        private const val NOTIFICATION_ID = 404
        private const val ALARM_NOTIFICATION_ID = 405
        private const val MISSED_NOTIFICATION_ID = 406
        private const val RESTART_REQUEST_CODE = 404
        private const val SNOOZE_REQUEST_CODE = 405
        private const val SNOOZE_DURATION_MS = 5 * 60 * 1000L
        private const val AUTO_TIMEOUT_MS = 3 * 60 * 1000L
        private const val TITLE_LOST = "Internet Connection Lost"
        private const val TITLE_RESTORED = "Internet Connection Restored"

        @Volatile var isRunning: Boolean = false
            private set
        @Volatile var alarmRinging: Boolean = false
            private set
        @Volatile var alarmTitle: String? = null
            private set
        @Volatile var alarmIsLost: Boolean = false
            private set

        /** Whether the user has the Sentinel switched on (it may still be down). */
        fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_SENTINEL_ENABLED, false)

        /**
         * Start again with the saved settings after the process was killed, without waiting for
         * Android's own restart, whose delay keeps growing with repeated kills.
         */
        fun restore(context: Context) {
            try {
                ContextCompat.startForegroundService(
                    context, Intent(context, NetworkWatcherService::class.java).setAction(ACTION_RESTORE)
                )
            } catch (e: Exception) {
                // Refused in the background: Android's own (slower) sticky restart still applies.
                Log.w(TAG, "restore rejected", e)
            }
        }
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
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WiFry::SentinelLock").apply {
            setReferenceCounted(false)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every delivery — including DISMISS/SNOOZE from notification actions, which arrive via
        // startForegroundService() — must be answered with startForeground(), even when we are
        // already in the foreground, or Android raises "did not then call Service.startForeground()".
        if (!promoteToForeground()) {
            // ForegroundServiceStartNotAllowedException: started from a restricted background
            // context. Leave the "enabled" pref alone so the next app launch heals.
            stopWatcher(clearAlarm = true)
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_STOP -> {
                saveConfigToPrefs(enabled = false)
                stopWatcher()
                return START_NOT_STICKY
            }
            ACTION_DISMISS -> {
                if (!isRunning) { stopWatcher(); return START_NOT_STICKY }
                dismissAlarm()
                return START_STICKY
            }
            ACTION_SNOOZE -> {
                if (!isRunning) { stopWatcher(); return START_NOT_STICKY }
                snoozeAlarm()
                return START_STICKY
            }
            ACTION_SNOOZE_EXPIRED -> {
                if (!isRunning) ensureStarted(fromPrefs = true)
                onSnoozeExpired()
                return START_STICKY
            }
            ACTION_START, ACTION_UPDATE_CONFIG -> {
                applyConfig(intent)
                saveConfigToPrefs(enabled = true)
                ensureStarted(fromPrefs = false)
                return START_STICKY
            }
        }

        // ACTION_RESTORE, null intent (sticky restart) or unknown action: restore from prefs.
        if (intent == null) {
            // The process was killed. Android staggers service restarts by ~10 s each, so whichever
            // of our services comes back first brings the firewall with it.
            FirewallController.sync(this)
        }
        if (isEnabled(this)) {
            ensureStarted(fromPrefs = true)
            return START_STICKY
        }
        stopWatcher()
        return START_NOT_STICKY
    }

    /** Register the network listener (caller has already promoted to foreground). Idempotent. */
    private fun ensureStarted(fromPrefs: Boolean) {
        if (fromPrefs) loadConfigFromPrefs()
        val justStarted = !isRunning
        isRunning = true
        registerNetworkListener()
        if (justStarted) GuardService.start(this)
    }

    private fun promoteToForeground(): Boolean = try {
        startForeground(NOTIFICATION_ID, buildOngoingNotification())
        true
    } catch (e: Exception) {
        Log.e(TAG, "startForeground rejected by system", e)
        false
    }

    private fun applyConfig(intent: Intent) {
        alertOnLost = intent.getBooleanExtra(EXTRA_LOST, alertOnLost)
        alertOnRestored = intent.getBooleanExtra(EXTRA_RESTORED, alertOnRestored)
        if (intent.hasExtra(EXTRA_SOUND_LOST)) soundLostUri = intent.getStringExtra(EXTRA_SOUND_LOST)
        if (intent.hasExtra(EXTRA_SOUND_RESTORED)) soundRestoredUri = intent.getStringExtra(EXTRA_SOUND_RESTORED)
        debounceDelayMs = intent.getLongExtra(EXTRA_DEBOUNCE, debounceDelayMs)
    }

    private fun saveConfigToPrefs(enabled: Boolean) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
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

    // ── Network monitoring ───────────────────────────────────────────────────

    private fun registerNetworkListener() {
        if (networkCallback != null) return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val caps = connectivityManager.getNetworkCapabilities(network)
                val isCaptive = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true
                if (!isCaptive) scheduleVerification()
            }
            override fun onLost(network: Network) {
                scheduleVerification()
            }
        }
        try {
            connectivityManager.registerNetworkCallback(request, networkCallback!!)
        } catch (e: Exception) {
            Log.w(TAG, "registerNetworkCallback failed", e)
            networkCallback = null
        }
    }

    private val verificationRunnable = Runnable {
        Thread {
            val reachable = verifySocketReachability()
            handler.post { processTransition(reachable) }
        }.start()
    }

    /** Debounced, wake-locked reachability check after any connectivity callback. */
    private fun scheduleVerification() {
        // Don't steal the long-hold wake lock from an active siren.
        if (!alarmRinging) acquireWakeLock(debounceDelayMs + 10_000L)
        handler.removeCallbacks(verificationRunnable)
        handler.postDelayed(verificationRunnable, debounceDelayMs)
    }

    private fun verifySocketReachability(): Boolean {
        val probes = listOf(
            InetSocketAddress("1.1.1.1", 53),
            InetSocketAddress("8.8.8.8", 53),
        )
        for (probe in probes) {
            try {
                Socket().use { it.connect(probe, 1500) }
                return true
            } catch (ignored: IOException) {
                // try next probe
            } catch (ignored: Exception) {
                // e.g. SecurityException — treat as unreachable and continue
            }
        }
        return false
    }

    private fun processTransition(connectedNow: Boolean) {
        if (!isInitialized) {
            isCurrentlyConnected = connectedNow
            isInitialized = true
            emitConnectionEvent("onConnectionStateChange", connectedNow)
            releaseWakeLockIfIdle()
            return
        }
        if (isCurrentlyConnected && !connectedNow) {
            isCurrentlyConnected = false
            emitConnectionEvent("onConnectionLost", false)
            if (alertOnLost) triggerSiren(isLost = true) else releaseWakeLockIfIdle()
        } else if (!isCurrentlyConnected && connectedNow) {
            isCurrentlyConnected = true
            emitConnectionEvent("onConnectionRestored", true)
            if (alertOnRestored) triggerSiren(isLost = false) else releaseWakeLockIfIdle()
        } else {
            releaseWakeLockIfIdle()
        }
    }

    private fun emitConnectionEvent(eventName: String, connected: Boolean) {
        val params = Arguments.createMap().apply { putBoolean("connected", connected) }
        RnEvents.emit(this, eventName, params)
    }

    // ── Alarm lifecycle ──────────────────────────────────────────────────────

    private fun triggerSiren(isLost: Boolean) {
        val title = if (isLost) TITLE_LOST else TITLE_RESTORED
        val sound = if (isLost) soundLostUri else soundRestoredUri

        cancelSnooze()
        alarmRinging = true
        alarmTitle = title
        alarmIsLost = isLost

        acquireWakeLock(AUTO_TIMEOUT_MS + 15_000L)
        startAudio(sound)
        startVibration()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        liftTotalSilence(nm)
        val channelId = ensureAlarmChannel(nm)
        // Cancel first so the post is a fresh *add* — that is the only case in which
        // Android launches the full-screen intent over the lock screen.
        nm.cancel(ALARM_NOTIFICATION_ID)
        nm.cancel(MISSED_NOTIFICATION_ID)
        nm.notify(ALARM_NOTIFICATION_ID, buildAlarmNotification(title, isLost, channelId))

        // Direct launch works when the app is in the foreground or "Display over other apps"
        // is granted; otherwise Android drops it silently and the full-screen intent takes over.
        try {
            startActivity(overlayIntent(title, isLost))
        } catch (e: Exception) {
            Log.d(TAG, "direct overlay launch blocked: ${e.message}")
        }

        emitAlarmState()
        handler.removeCallbacks(autoTimeoutRunnable)
        handler.postDelayed(autoTimeoutRunnable, AUTO_TIMEOUT_MS)
    }

    private fun dismissAlarm() {
        handler.removeCallbacks(autoTimeoutRunnable)
        cancelSnooze()
        silenceAlarm()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(ALARM_NOTIFICATION_ID)
        nm.cancel(MISSED_NOTIFICATION_ID)
        nm.notify(NOTIFICATION_ID, buildOngoingNotification())
        AlarmDismissActivity.finishIfShowing()
        emitAlarmState()
    }

    private fun snoozeAlarm() {
        val wasLost = alarmIsLost
        val wasRinging = alarmRinging
        handler.removeCallbacks(autoTimeoutRunnable)
        silenceAlarm()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(ALARM_NOTIFICATION_ID)
        nm.cancel(MISSED_NOTIFICATION_ID)
        AlarmDismissActivity.finishIfShowing()
        emitAlarmState()
        if (!wasRinging) return

        snoozedIsLost = wasLost
        nm.notify(NOTIFICATION_ID, buildOngoingNotification("Snoozed — alarm re-checks in 5 minutes"))
        val at = SystemClock.elapsedRealtime() + SNOOZE_DURATION_MS
        val pi = servicePendingIntent(ACTION_SNOOZE_EXPIRED, SNOOZE_REQUEST_CODE)
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
            }
        } catch (e: Exception) {
            Log.w(TAG, "snooze alarm scheduling failed, falling back to handler", e)
            handler.postDelayed({ onSnoozeExpired() }, SNOOZE_DURATION_MS)
        }
    }

    private fun cancelSnooze() {
        snoozedIsLost = null
        try {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.cancel(servicePendingIntent(ACTION_SNOOZE_EXPIRED, SNOOZE_REQUEST_CODE))
        } catch (ignored: Exception) {}
    }

    /** Snooze elapsed: re-ring only if the condition that raised the alarm still holds. */
    private fun onSnoozeExpired() {
        val wasLost = snoozedIsLost ?: return
        snoozedIsLost = null
        acquireWakeLock(20_000L)
        Thread {
            val reachable = verifySocketReachability()
            handler.post {
                val stillSame = if (wasLost) !reachable else reachable
                if (stillSame) {
                    isCurrentlyConnected = reachable
                    triggerSiren(isLost = wasLost)
                } else {
                    // State changed while snoozed; let the normal transition logic handle it.
                    processTransition(reachable)
                    if (!alarmRinging) {
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                        nm.notify(NOTIFICATION_ID, buildOngoingNotification())
                    }
                }
            }
        }.start()
    }

    /** 3-minute cap: stop the noise but leave a dismissible trace in the shade. */
    private fun autoSilenceAlarm() {
        val title = alarmTitle ?: return
        val isLost = alarmIsLost
        silenceAlarm()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(ALARM_NOTIFICATION_ID)
        ensureAlarmChannel(nm)
        val missed = NotificationCompat.Builder(this, CHANNEL_ID_ALARM)
            .setContentTitle((if (isLost) "📵 " else "✅ ") + title)
            .setContentText("Alarm auto-silenced after 3 minutes")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setSound(null)
            .build()
        nm.notify(MISSED_NOTIFICATION_ID, missed)
        nm.notify(NOTIFICATION_ID, buildOngoingNotification())
        AlarmDismissActivity.finishIfShowing()
        emitAlarmState()
    }

    /** Stop audio/vibration and clear the ringing flags. Does not touch notifications. */
    private fun silenceAlarm() {
        stopAudio()
        vibrator?.cancel()
        alarmRinging = false
        alarmTitle = null
        restoreInterruptionFilter()
        releaseWakeLockIfIdle()
    }

    // ── Do Not Disturb handling ──────────────────────────────────────────────

    /**
     * "Total silence" (INTERRUPTION_FILTER_NONE) mutes even the alarm stream and hides
     * every notification. With DND access we lift it to "Alarms only" for the duration of
     * the siren and put it back afterwards. Without access this is a no-op; the alarm
     * channel's DND bypass + CATEGORY_ALARM still cover the default "Priority only" mode.
     */
    private fun liftTotalSilence(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        try {
            if (!nm.isNotificationPolicyAccessGranted) return
            val current = nm.currentInterruptionFilter
            if (current == NotificationManager.INTERRUPTION_FILTER_NONE) {
                if (restoreInterruptionFilter == null) restoreInterruptionFilter = current
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
            }
        } catch (e: Exception) {
            Log.w(TAG, "could not lift Total silence", e)
        }
    }

    private fun restoreInterruptionFilter() {
        val previous = restoreInterruptionFilter ?: return
        restoreInterruptionFilter = null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.isNotificationPolicyAccessGranted &&
                nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALARMS
            ) {
                nm.setInterruptionFilter(previous)
            }
        } catch (e: Exception) {
            Log.w(TAG, "could not restore interruption filter", e)
        }
    }

    private fun emitAlarmState() {
        val map = Arguments.createMap().apply {
            putBoolean("ringing", alarmRinging)
            putString("title", alarmTitle)
            putBoolean("isLost", alarmIsLost)
        }
        RnEvents.emit(this, EVENT_ALARM_STATE, map)
    }

    // ── Audio / vibration / wake lock ────────────────────────────────────────

    private fun startAudio(uriString: String?) {
        stopAudio()
        try {
            val uri = if (!uriString.isNullOrEmpty()) Uri.parse(uriString)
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
            Log.w(TAG, "alarm audio failed", e)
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

    private fun stopAudio() {
        mediaPlayer?.let {
            try {
                if (it.isPlaying) it.stop()
                it.reset()
                it.release()
            } catch (ignored: Exception) {}
        }
        mediaPlayer = null
    }

    private fun acquireWakeLock(timeoutMs: Long) {
        try { wakeLock?.acquire(timeoutMs) } catch (ignored: Exception) {}
    }

    private fun releaseWakeLockIfIdle() {
        if (alarmRinging) return
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (ignored: Exception) {}
    }

    // ── Teardown ─────────────────────────────────────────────────────────────

    private fun stopWatcher(clearAlarm: Boolean = true) {
        handler.removeCallbacks(autoTimeoutRunnable)
        handler.removeCallbacks(verificationRunnable)
        cancelSnooze()
        if (clearAlarm) {
            silenceAlarm()
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(ALARM_NOTIFICATION_ID)
            AlarmDismissActivity.finishIfShowing()
            emitAlarmState()
        }
        networkCallback?.let {
            try { connectivityManager.unregisterNetworkCallback(it) } catch (ignored: Exception) {}
        }
        networkCallback = null
        isRunning = false
        isInitialized = false
        GuardService.stopIfUnused(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_SENTINEL_ENABLED, false)) {
            val pi = servicePendingIntent(ACTION_START, RESTART_REQUEST_CODE)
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
        // Do not clear the "enabled" pref here: a system kill must not look like a user opt-out.
        handler.removeCallbacks(autoTimeoutRunnable)
        handler.removeCallbacks(verificationRunnable)
        silenceAlarm()
        networkCallback?.let {
            try { connectivityManager.unregisterNetworkCallback(it) } catch (ignored: Exception) {}
        }
        networkCallback = null
        isRunning = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ── Notifications / intents ──────────────────────────────────────────────

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, NetworkWatcherService::class.java).setAction(action)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            PendingIntent.getForegroundService(this, requestCode, intent, flags)
        else
            PendingIntent.getService(this, requestCode, intent, flags)
    }

    private fun overlayIntent(title: String, isLost: Boolean): Intent =
        Intent(this, AlarmDismissActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(AlarmDismissActivity.EXTRA_TITLE, title)
            putExtra(AlarmDismissActivity.EXTRA_IS_LOST, isLost)
        }

    private fun newAlarmChannel(id: String) = NotificationChannel(
        id, "WiFry Connection Alarms", NotificationManager.IMPORTANCE_HIGH
    ).apply {
        description = "Full-screen network drop / restore alarms"
        setSound(null, null)          // audio is driven by MediaPlayer on the alarm stream
        enableVibration(false)        // vibration is driven manually
        setBypassDnd(true)            // honoured only while the app holds DND access
        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
    }

    /**
     * Returns the channel to post the alarm on. Android silently drops `setBypassDnd(true)`
     * for apps without DND access, and a channel's bypass flag is fixed at creation. So once
     * the user grants access we (re)create the channel and, if the original can't be
     * upgraded, switch to a dedicated DND-bypassing channel.
     */
    private fun ensureAlarmChannel(nm: NotificationManager): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return CHANNEL_ID_ALARM
        // The legacy channel carried a default notification sound on top of our own alarm audio.
        try { nm.deleteNotificationChannel(LEGACY_CHANNEL_ID_ALARM) } catch (ignored: Exception) {}

        // Re-submitting an existing channel is allowed and upgrades bypassDnd when access exists.
        nm.createNotificationChannel(newAlarmChannel(CHANNEL_ID_ALARM))
        val hasDndAccess = try { nm.isNotificationPolicyAccessGranted } catch (e: Exception) { false }
        if (!hasDndAccess) return CHANNEL_ID_ALARM
        if (nm.getNotificationChannel(CHANNEL_ID_ALARM)?.canBypassDnd() == true) return CHANNEL_ID_ALARM

        nm.createNotificationChannel(newAlarmChannel(CHANNEL_ID_ALARM_DND))
        return if (nm.getNotificationChannel(CHANNEL_ID_ALARM_DND)?.canBypassDnd() == true)
            CHANNEL_ID_ALARM_DND else CHANNEL_ID_ALARM
    }

    private fun buildAlarmNotification(title: String, isLost: Boolean, channelId: String): Notification {
        val fullScreen = PendingIntent.getActivity(
            this, 2, overlayIntent(title, isLost),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, channelId)
            .setContentTitle((if (isLost) "📵 " else "✅ ") + title)
            .setContentText("Tap DISMISS or SNOOZE (5 min) to silence the alarm")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(fullScreen, true)
            .setContentIntent(fullScreen)
            .setOngoing(true)
            .setAutoCancel(false)
            .setSound(null)
            .setDefaults(0)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "DISMISS",
                servicePendingIntent(ACTION_DISMISS, 0))
            .addAction(android.R.drawable.ic_menu_recent_history, "SNOOZE (5 MIN)",
                servicePendingIntent(ACTION_SNOOZE, 1))
            .build()
    }

    private fun buildOngoingNotification(
        text: String = "Monitoring network transitions in real-time…"
    ): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "WiFry Sentinel", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("WiFry Sentinel Active")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        packageManager.getLaunchIntentForPackage(packageName)?.let {
            builder.setContentIntent(
                PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )
        }
        return builder.build()
    }
}
