package com.wifry.focus

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.facebook.react.bridge.*
import com.wifry.firewall.FirewallController
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Native module that schedules and enforces Focus Profile time windows.
 *
 * Each enabled Focus Profile has a start time and an end time (windows may cross midnight).
 * When a boundary fires, FocusProfileReceiver asks FirewallController to resync, which
 * merges every currently-active profile with the user's manual blocklist.
 *
 * Profiles are persisted to SharedPreferences (key: "focus_profiles_json")
 * so BootReceiver can re-schedule alarms after a reboot.
 */
class FocusProfileModule(private val reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext) {

    override fun getName(): String = "FocusProfileModule"

    companion object {
        const val PREFS_NAME = "wifry_prefs"
        const val KEY_PROFILES = "focus_profiles_json"
        private const val TAG = "FocusProfileModule"

        /** Call from BootReceiver / anywhere to re-arm all scheduled alarms. */
        fun rescheduleAll(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val json = prefs.getString(KEY_PROFILES, null) ?: return
            try {
                val profiles = JSONArray(json)
                for (i in 0 until profiles.length()) {
                    scheduleProfile(context, profiles.getJSONObject(i))
                }
            } catch (e: Exception) {
                Log.w(TAG, "rescheduleAll failed", e)
            }
        }

        /** Union of blockedPackages from every enabled profile whose window is active right now. */
        fun activeBlocklist(context: Context): Set<String> {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val json = prefs.getString(KEY_PROFILES, null) ?: return emptySet()
            val result = HashSet<String>()
            try {
                val profiles = JSONArray(json)
                val now = Calendar.getInstance()
                for (i in 0 until profiles.length()) {
                    val p = profiles.getJSONObject(i)
                    if (!p.optBoolean("enabled", false)) continue
                    if (!isProfileCurrentlyActive(p, now)) continue
                    val pkgs = p.optJSONArray("blockedPackages") ?: continue
                    for (j in 0 until pkgs.length()) result.add(pkgs.getString(j))
                }
            } catch (e: Exception) {
                Log.w(TAG, "activeBlocklist failed", e)
            }
            return result
        }

        /**
         * True if [now] falls inside the profile's window. Windows whose end is at or before
         * their start wrap past midnight (e.g. 22:00 → 02:00 on Mon means Mon 22:00 → Tue 02:00).
         */
        fun isProfileCurrentlyActive(profile: JSONObject, now: Calendar = Calendar.getInstance()): Boolean {
            val activeDays = profile.optJSONArray("activeDays") ?: return false
            val days = (0 until activeDays.length()).map { activeDays.getInt(it) }.toSet()
            if (days.isEmpty()) return false

            val startMins = profile.optInt("startHour", 9) * 60 + profile.optInt("startMinute", 0)
            val endMins = profile.optInt("endHour", 17) * 60 + profile.optInt("endMinute", 0)
            val todayDow = now.get(Calendar.DAY_OF_WEEK) - 1 // 0=Sun
            val nowMins = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)

            if (endMins > startMins) {
                return todayDow in days && nowMins >= startMins && nowMins < endMins
            }
            if (endMins == startMins) return false
            // Wrapped window: tonight's head, or the tail of a window that started yesterday.
            if (todayDow in days && nowMins >= startMins) return true
            val yesterdayDow = (todayDow + 6) % 7
            return yesterdayDow in days && nowMins < endMins
        }

        fun scheduleProfile(context: Context, profile: JSONObject) {
            val enabled = profile.optBoolean("enabled", false)
            val id = profile.optString("id", "").ifEmpty { return }

            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

            // Cancel any existing alarms for this profile first
            for (type in listOf("start", "end")) {
                val cancelPi = PendingIntent.getBroadcast(
                    context, alarmRequestCode(id, type),
                    buildAlarmIntent(context, id, type),
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                )
                cancelPi?.let { am.cancel(it) }
            }

            if (!enabled) return

            val activeDays = profile.optJSONArray("activeDays") ?: return
            val startHour = profile.optInt("startHour", 9)
            val startMinute = profile.optInt("startMinute", 0)
            val endHour = profile.optInt("endHour", 17)
            val endMinute = profile.optInt("endMinute", 0)
            val wraps = (endHour * 60 + endMinute) <= (startHour * 60 + startMinute)

            for (type in listOf("start", "end")) {
                val (hour, minute) = if (type == "start") Pair(startHour, startMinute)
                                     else Pair(endHour, endMinute)
                // The end of a window that crosses midnight lands on the *next* calendar day.
                val dayShift = if (type == "end" && wraps) 1 else 0
                val triggerMs = nextTriggerMillis(activeDays, hour, minute, dayShift)

                val pi = PendingIntent.getBroadcast(
                    context,
                    alarmRequestCode(id, type),
                    buildAlarmIntent(context, id, type),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                try {
                    val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
                    if (canExact) {
                        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
                    } else {
                        // SCHEDULE_EXACT_ALARM not granted (default-denied on Android 13+):
                        // fall back to an inexact alarm rather than throwing SecurityException.
                        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "schedule $type for $id failed", e)
                }
            }
        }

        private fun buildAlarmIntent(context: Context, profileId: String, type: String): Intent =
            Intent(context, FocusProfileReceiver::class.java).apply {
                action = if (type == "start") FocusProfileReceiver.ACTION_PROFILE_START
                          else FocusProfileReceiver.ACTION_PROFILE_END
                putExtra(FocusProfileReceiver.EXTRA_PROFILE_ID, profileId)
            }

        private fun alarmRequestCode(profileId: String, type: String): Int =
            (profileId + type).hashCode() and 0x7FFFFFFF

        /**
         * Next wall-clock millisecond for [hour]:[minute] on one of [activeDays] (shifted by [dayShift] days).
         */
        private fun nextTriggerMillis(activeDays: JSONArray, hour: Int, minute: Int, dayShift: Int): Long {
            val now = Calendar.getInstance()
            val days = (0 until activeDays.length()).map { (activeDays.getInt(it) + dayShift) % 7 }.toSet()

            val candidate = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }

            if (candidate.before(now)) candidate.add(Calendar.DAY_OF_YEAR, 1)

            for (offset in 0..6) {
                val dayOfWeek = candidate.get(Calendar.DAY_OF_WEEK) - 1 // 0=Sun
                if (dayOfWeek in days) return candidate.timeInMillis
                candidate.add(Calendar.DAY_OF_YEAR, 1)
            }

            return System.currentTimeMillis() + AlarmManager.INTERVAL_DAY
        }
    }

    /**
     * Save profiles JSON, re-schedule all AlarmManager triggers, and apply immediately
     * (so editing a profile whose window is open right now takes effect at once).
     */
    @ReactMethod
    fun syncProfiles(profilesJson: String, promise: Promise) {
        try {
            val profiles = JSONArray(profilesJson)
            val prefs = reactContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY_PROFILES, profilesJson).apply()

            for (i in 0 until profiles.length()) {
                scheduleProfile(reactContext, profiles.getJSONObject(i))
            }
            FirewallController.sync(reactContext)
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("FOCUS_SYNC_ERROR", e.localizedMessage)
        }
    }

    /** Cancel all scheduled alarms (e.g. when all profiles are deleted). */
    @ReactMethod
    fun cancelAll(promise: Promise) {
        try {
            val prefs = reactContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val json = prefs.getString(KEY_PROFILES, null)
            if (json != null) {
                val profiles = JSONArray(json)
                val am = reactContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                for (i in 0 until profiles.length()) {
                    val id = profiles.getJSONObject(i).optString("id", "")
                    for (type in listOf("start", "end")) {
                        val pi = PendingIntent.getBroadcast(
                            reactContext, alarmRequestCode(id, type),
                            buildAlarmIntent(reactContext, id, type),
                            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
                        )
                        pi?.let { am.cancel(it) }
                    }
                }
            }
            prefs.edit().remove(KEY_PROFILES).apply()
            FirewallController.sync(reactContext)
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("FOCUS_CANCEL_ERROR", e.localizedMessage)
        }
    }
}
