package com.wifry.alarm

import android.content.Intent
import com.facebook.react.bridge.*

/**
 * React Native bridge for the Network Watcher / Alarm engine.
 * Exposes startMonitoring, stopMonitoring, and dismissCurrentAlarm to JS.
 */
class ConnectionMonitorModule(private val reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext) {

    override fun getName(): String = "ConnectionMonitorModule"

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
            val intent = Intent(reactContext, NetworkWatcherService::class.java).apply {
                action = NetworkWatcherService.ACTION_START
                putExtra(NetworkWatcherService.EXTRA_LOST, alertOnLost)
                putExtra(NetworkWatcherService.EXTRA_RESTORED, alertOnRestored)
                putExtra(NetworkWatcherService.EXTRA_SOUND_LOST, soundLostUri)
                putExtra(NetworkWatcherService.EXTRA_SOUND_RESTORED, soundRestoredUri)
                putExtra(NetworkWatcherService.EXTRA_DEBOUNCE, debounceMs.toLong())
            }
            reactContext.startForegroundService(intent)
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("MONITOR_START_ERROR", e.localizedMessage)
        }
    }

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
            val intent = Intent(reactContext, NetworkWatcherService::class.java).apply {
                action = NetworkWatcherService.ACTION_UPDATE_CONFIG
                putExtra(NetworkWatcherService.EXTRA_LOST, alertOnLost)
                putExtra(NetworkWatcherService.EXTRA_RESTORED, alertOnRestored)
                putExtra(NetworkWatcherService.EXTRA_SOUND_LOST, soundLostUri)
                putExtra(NetworkWatcherService.EXTRA_SOUND_RESTORED, soundRestoredUri)
                putExtra(NetworkWatcherService.EXTRA_DEBOUNCE, debounceMs.toLong())
            }
            reactContext.startService(intent)
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("MONITOR_CONFIG_ERROR", e.localizedMessage)
        }
    }

    @ReactMethod
    fun stopMonitoring(promise: Promise) {
        try {
            val intent = Intent(reactContext, NetworkWatcherService::class.java).apply {
                action = NetworkWatcherService.ACTION_STOP
            }
            reactContext.startService(intent)
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("MONITOR_STOP_ERROR", e.localizedMessage)
        }
    }

    @ReactMethod
    fun dismissCurrentAlarm(promise: Promise) {
        try {
            val intent = Intent(reactContext, NetworkWatcherService::class.java).apply {
                action = NetworkWatcherService.ACTION_DISMISS
            }
            reactContext.startService(intent)
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("DISMISS_ERROR", e.localizedMessage)
        }
    }
}
