package com.wifry.permission

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.facebook.react.bridge.*
import com.wifry.firewall.FirewallController

/**
 * Native bridge for inspecting and requesting the Android permissions the
 * firewall and the Sentinel alarm depend on:
 * - Notifications (Android 13+ runtime permission / channel-level toggle)
 * - Full-screen intent (Android 14+ special permission — required for lock-screen alarms)
 * - Battery optimization exclusion (Doze mode)
 * - Exact Alarm scheduling (Android 12+)
 * - System overlay / draw over apps (lets the alarm overlay appear while unlocked & in background)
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
            val notificationManager = reactContext.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager

            // 1. Notifications (covers the API 33 runtime permission and app-level toggle on older versions)
            map.putBoolean("postNotifications", NotificationManagerCompat.from(reactContext).areNotificationsEnabled())

            // 2. VPN Prepared
            map.putBoolean(
                "vpnPrepared",
                FirewallController.checkVpnReadiness(reactContext) == FirewallController.VpnReadiness.READY
            )

            // 3. Ignoring Battery Optimizations
            val powerManager = reactContext.getSystemService(Context.POWER_SERVICE) as PowerManager
            map.putBoolean("ignoringBatteryOptimizations", powerManager.isIgnoringBatteryOptimizations(pkgName))

            // 4. Exact Alarm Permission (API 31+)
            val alarmManager = reactContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val canScheduleExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                alarmManager.canScheduleExactAlarms()
            } else true
            map.putBoolean("canScheduleExactAlarms", canScheduleExact)

            // 5. System Overlay / Draw over other apps
            map.putBoolean("canDrawOverlays", Settings.canDrawOverlays(reactContext))

            // 6. Full-screen intent (API 34+ is default-denied for non-alarm-category apps)
            val canFullScreen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                notificationManager.canUseFullScreenIntent()
            } else true
            map.putBoolean("canUseFullScreenIntent", canFullScreen)

            // 7. Do Not Disturb access — lets the alarm channel bypass DND and lets the
            //    service lift "Total silence" while the siren rings
            map.putBoolean("dndAccess", notificationManager.isNotificationPolicyAccessGranted)

            // 8. Alarm stream muted → the siren would be silent
            val audioManager = reactContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            map.putBoolean("alarmVolumeMuted", audioManager.getStreamVolume(AudioManager.STREAM_ALARM) == 0)

            promise.resolve(map)
        } catch (e: Exception) {
            promise.reject("CHECK_PERMISSION_ERROR", e.localizedMessage)
        }
    }

    private fun launch(intent: Intent) {
        val activity = reactContext.currentActivity
        if (activity != null) {
            activity.startActivity(intent)
        } else {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            reactContext.startActivity(intent)
        }
    }

    @ReactMethod
    fun requestIgnoreBatteryOptimizations(promise: Promise) {
        try {
            val pkgName = reactContext.packageName
            launch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$pkgName")
            })
            promise.resolve(true)
        } catch (e: Exception) {
            try {
                launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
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
                launch(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:${reactContext.packageName}")
                })
            }
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("EXACT_ALARM_PERM_ERROR", e.localizedMessage)
        }
    }

    @ReactMethod
    fun requestOverlayPermission(promise: Promise) {
        try {
            launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                data = Uri.parse("package:${reactContext.packageName}")
            })
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("OVERLAY_PERM_ERROR", e.localizedMessage)
        }
    }

    /** Android 14+: open the per-app "Full screen notifications" toggle. No-op on older versions. */
    @ReactMethod
    fun requestFullScreenIntentPermission(promise: Promise) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                launch(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                    data = Uri.parse("package:${reactContext.packageName}")
                })
            }
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("FSI_PERM_ERROR", e.localizedMessage)
        }
    }

    /** Open the system "Do Not Disturb access" list where the user can allow WiFry. */
    @ReactMethod
    fun requestDndAccess(promise: Promise) {
        try {
            launch(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("DND_ACCESS_ERROR", e.localizedMessage)
        }
    }

    @ReactMethod
    fun openNotificationSettings(promise: Promise) {
        try {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, reactContext.packageName)
                }
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${reactContext.packageName}")
                }
            }
            launch(intent)
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("NOTIF_SETTINGS_ERROR", e.localizedMessage)
        }
    }

    /** System VPN settings — where the user can enable "Always-on VPN" for true boot persistence. */
    @ReactMethod
    fun openVpnSettings(promise: Promise) {
        try {
            launch(Intent(Settings.ACTION_VPN_SETTINGS))
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("VPN_SETTINGS_ERROR", e.localizedMessage)
        }
    }

    @ReactMethod
    fun openAppSettings(promise: Promise) {
        try {
            launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${reactContext.packageName}")
            })
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("SETTINGS_OPEN_ERROR", e.localizedMessage)
        }
    }
}
