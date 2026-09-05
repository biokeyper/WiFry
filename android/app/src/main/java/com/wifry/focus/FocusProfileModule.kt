package com.wifry.focus

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import com.facebook.react.bridge.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Native module that schedules and enforces Focus Profile time windows.
 *
 * Each enabled Focus Profile has a start time and an end time.
 * When a boundary fires, FocusProfileReceiver computes the union of all
 * currently active profiles' blocklists and calls LocalFirewallService.
 *
 * Profiles are persisted to SharedPreferences (key: "focus_profiles_json")
 * so the BootReceiver can re-schedule alarms after a reboot.
 */
class FocusProfileModule(private val reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext) {

    override fun getName(): String = "FocusProfileModule"

    companion object {
        const val PREFS_NAME = "wifry_prefs"
        const val KEY_PROFILES = "focus_profiles_json"

        /** Call from BootReceiver / anywhere to re-arm all scheduled alarms. */
        fun rescheduleAll(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val json = prefs.getString(KEY_PROFILES, null) ?: return
            try {
                val profiles = JSONArray(json)
                for (i in 0 until profiles.length()) {
                    scheduleProfile(context, profiles.getJSONObject(i))
                }
            } catch (ignored: Exception) {}
        }

        fun scheduleProfile(context: Context, profile: JSONObject) {
            val enabled = profile.optBoolean("enabled", false)
            val id = profile.optString("id", "") .ifEmpty { return }

            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

            // Cancel any existing alarms for this profile first
            for (type in listOf("start", "end")) {
                val cancelIntent = buildAlarmIntent(context, id, type)
                val cancelPi = PendingIntent.getBroadcast(
                    context, alarmRequestCode(id, type),
                    cancelIntent,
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

            // Schedule the next start and end triggers
            for (type in listOf("start", "end")) {
                val (hour, minute) = if (type == "start") Pair(startHour, startMinute)
                                     else Pair(endHour, endMinute)

                val triggerMs = nextTriggerMillis(activeDays, hour, minute)

                val pi = PendingIntent.getBroadcast(
                    context,
                    alarmRequestCode(id, type),
                    buildAlarmIntent(context, id, type),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pi)
                } else {
                    am.setExact(AlarmManager.RTC_WAKEUP, triggerMs, pi)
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
         * Compute the next wall-clock millisecond for [hour]:[minute] on one of [activeDays].
         * If today qualifies and the time hasn't passed, uses today; otherwise advances to next valid day.
         */
        private fun nextTriggerMillis(activeDays: JSONArray, hour: Int, minute: Int): Long {
            val now = Calendar.getInstance()
            val days = (0 until activeDays.length()).map { activeDays.getInt(it) }.toSet()

            val candidate = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }

            // If today's trigger time has already passed, start from tomorrow
            if (candidate.before(now)) candidate.add(Calendar.DAY_OF_YEAR, 1)

            // Walk forward up to 7 days to find the next active day
            for (offset in 0..6) {
                val dayOfWeek = candidate.get(Calendar.DAY_OF_WEEK) - 1 // 0=Sun
                if (dayOfWeek in days) return candidate.timeInMillis
                candidate.add(Calendar.DAY_OF_YEAR, 1)
            }

            // Fallback: 24h from now (should never happen if activeDays is non-empty)
            return System.currentTimeMillis() + AlarmManager.INTERVAL_DAY
        }
    }

    /**
     * Save profiles JSON string and re-schedule all AlarmManager triggers.
     * Called from JS whenever profiles change.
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
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("FOCUS_CANCEL_ERROR", e.localizedMessage)
        }
    }
}
