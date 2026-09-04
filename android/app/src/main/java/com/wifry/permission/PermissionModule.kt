package com.wifry.permission

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.facebook.react.bridge.*

/**
 * Native bridge for inspecting and requesting critical Android permissions:
 * - Notification permission (Android 13+)
 * - Battery optimization exclusion (Doze mode)
 * - Exact Alarm scheduling (Android 12+)
 * - System overlay / draw over apps
 * - VPN Service authorization status
 */
class PermissionModule(private val reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext) {

    override fun getName(): String = "PermissionModule"

    @ReactMethod
    fun checkPermissionStatus(promise: Promise) {
        try {
            val map = Arguments.createMap()
            val pkgName = reactContext.packageName

            // 1. Post Notifications (API 33+)
            val postNotifications = if (Build.VERSION.SDK_INT >= 33) {
                ContextCompat.checkSelfPermission(
                    reactContext,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
            map.putBoolean("postNotifications", postNotifications)

            // 2. VPN Prepared
            val vpnPrepared = VpnService.prepare(reactContext) == null
            map.putBoolean("vpnPrepared", vpnPrepared)

            // 3. Ignoring Battery Optimizations
            val powerManager = reactContext.getSystemService(Context.POWER_SERVICE) as PowerManager
            val ignoringBattery = powerManager.isIgnoringBatteryOptimizations(pkgName)
            map.putBoolean("ignoringBatteryOptimizations", ignoringBattery)

            // 4. Exact Alarm Permission (API 31+)
            val alarmManager = reactContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val canScheduleExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                alarmManager.canScheduleExactAlarms()
            } else {
                true
            }
            map.putBoolean("canScheduleExactAlarms", canScheduleExact)

            // 5. System Overlay / Draw over other apps
            val canDrawOverlays = Settings.canDrawOverlays(reactContext)
            map.putBoolean("canDrawOverlays", canDrawOverlays)

            promise.resolve(map)
        } catch (e: Exception) {
            promise.reject("CHECK_PERMISSION_ERROR", e.localizedMessage)
        }
    }

    @ReactMethod
    fun requestIgnoreBatteryOptimizations(promise: Promise) {
        try {
            val activity = reactContext.currentActivity
            val pkgName = reactContext.packageName
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$pkgName")
            }
            if (activity != null) {
                activity.startActivity(intent)
            } else {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                reactContext.startActivity(intent)
            }
            promise.resolve(true)
        } catch (e: Exception) {
            try {
                val fallbackIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                reactContext.startActivity(fallbackIntent)
                promise.resolve(true)
            } catch (ex: Exception) {
                promise.reject("BATTERY_PERM_ERROR", ex.localizedMessage)
            }
        }
    }

    @ReactMethod
    fun requestExactAlarmPermission(promise: Promise) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val pkgName = reactContext.packageName
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:$pkgName")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                reactContext.startActivity(intent)
            }
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("EXACT_ALARM_PERM_ERROR", e.localizedMessage)
        }
    }

    @ReactMethod
    fun requestOverlayPermission(promise: Promise) {
        try {
            val pkgName = reactContext.packageName
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                data = Uri.parse("package:$pkgName")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            reactContext.startActivity(intent)
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("OVERLAY_PERM_ERROR", e.localizedMessage)
        }
    }

    @ReactMethod
    fun openAppSettings(promise: Promise) {
        try {
            val pkgName = reactContext.packageName
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$pkgName")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            reactContext.startActivity(intent)
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("SETTINGS_OPEN_ERROR", e.localizedMessage)
        }
    }
}
