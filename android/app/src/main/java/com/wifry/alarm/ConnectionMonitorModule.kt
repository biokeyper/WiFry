package com.wifry.alarm

import android.content.Intent
import androidx.core.content.ContextCompat
import com.facebook.react.bridge.*

/**
 * React Native bridge for the Network Watcher / Alarm engine.
 */
class ConnectionMonitorModule(private val reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext) {

    override fun getName(): String = "ConnectionMonitorModule"

    private fun configIntent(
        action: String,
        alertOnLost: Boolean,
        alertOnRestored: Boolean,
        soundLostUri: String?,
        soundRestoredUri: String?,
        debounceMs: Double
    ): Intent = Intent(reactContext, NetworkWatcherService::class.java).apply {
        this.action = action
        putExtra(NetworkWatcherService.EXTRA_LOST, alertOnLost)
        putExtra(NetworkWatcherService.EXTRA_RESTORED, alertOnRestored)
        putExtra(NetworkWatcherService.EXTRA_SOUND_LOST, soundLostUri)
        putExtra(NetworkWatcherService.EXTRA_SOUND_RESTORED, soundRestoredUri)
        putExtra(NetworkWatcherService.EXTRA_DEBOUNCE, debounceMs.toLong())
    }

    @ReactMethod
    fun startMonitoring(
        alertOnLost: Boolean,
        alertOnRestored: Boolean,
        soundLostUri: String?,
        soundRestoredUri: String?,
        debounceMs: Double,
        promise: Promise
    ) {
        try {
            val intent = configIntent(
                NetworkWatcherService.ACTION_START,
                alertOnLost, alertOnRestored, soundLostUri, soundRestoredUri, debounceMs
            )
            ContextCompat.startForegroundService(reactContext, intent)
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("MONITOR_START_ERROR", e.localizedMessage)
        }
    }

    /** Update config; (re)starts the service if it isn't running so settings always take effect. */
    @ReactMethod
    fun updateConfig(
        alertOnLost: Boolean,
        alertOnRestored: Boolean,
        soundLostUri: String?,
        soundRestoredUri: String?,
        debounceMs: Double,
        promise: Promise
    ) {
        try {
            val intent = configIntent(
                NetworkWatcherService.ACTION_UPDATE_CONFIG,
                alertOnLost, alertOnRestored, soundLostUri, soundRestoredUri, debounceMs
            )
            ContextCompat.startForegroundService(reactContext, intent)
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("MONITOR_CONFIG_ERROR", e.localizedMessage)
        }
    }

    @ReactMethod
    fun stopMonitoring(promise: Promise) {
        sendAction(NetworkWatcherService.ACTION_STOP, "MONITOR_STOP_ERROR", promise)
    }

    @ReactMethod
    fun dismissCurrentAlarm(promise: Promise) {
        sendAction(NetworkWatcherService.ACTION_DISMISS, "DISMISS_ERROR", promise)
    }

    @ReactMethod
    fun snoozeCurrentAlarm(promise: Promise) {
        sendAction(NetworkWatcherService.ACTION_SNOOZE, "SNOOZE_ERROR", promise)
    }

    /** Live service + alarm state so the UI can render an in-app dismiss banner. */
    @ReactMethod
    fun getMonitorStatus(promise: Promise) {
        try {
            val map = Arguments.createMap().apply {
                putBoolean("running", NetworkWatcherService.isRunning)
                putBoolean("alarmRinging", NetworkWatcherService.alarmRinging)
                putString("alarmTitle", NetworkWatcherService.alarmTitle)
                putBoolean("alarmIsLost", NetworkWatcherService.alarmIsLost)
            }
            promise.resolve(map)
        } catch (e: Exception) {
            promise.reject("MONITOR_STATUS_ERROR", e.localizedMessage)
        }
    }

    // Required by NativeEventEmitter; events are emitted via RnEvents.
    @ReactMethod
    fun addListener(eventName: String) {}

    @ReactMethod
    fun removeListeners(count: Double) {}

    private fun sendAction(action: String, errorCode: String, promise: Promise) {
        try {
            val intent = Intent(reactContext, NetworkWatcherService::class.java).setAction(action)
            if (NetworkWatcherService.isRunning) {
                try {
                    reactContext.startService(intent)
                } catch (e: Exception) {
                    ContextCompat.startForegroundService(reactContext, intent)
                }
            } else if (action == NetworkWatcherService.ACTION_STOP) {
                // Service not running: just make sure the persisted flag is off.
                reactContext.getSharedPreferences("wifry_prefs", android.content.Context.MODE_PRIVATE)
                    .edit().putBoolean("sentinel_enabled", false).apply()
            }
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject(errorCode, e.localizedMessage)
        }
    }
}
