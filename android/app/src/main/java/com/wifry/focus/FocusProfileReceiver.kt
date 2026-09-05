package com.wifry.focus

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.wifry.firewall.LocalFirewallService
import org.json.JSONArray

/**
 * AlarmManager BroadcastReceiver that fires at Focus Profile start/end boundaries.
 *
 * On ACTION_PROFILE_START: computes the union blocklist of all currently-active profiles
 *   (by checking current wall-clock time against each profile's schedule), then starts
 *   LocalFirewallService with that blocklist.
 *
 * On ACTION_PROFILE_END: recomputes the active blocklist — if no profiles are active,
 *   stops the firewall. If another profile is still active, updates the blocklist.
 *
 * Also re-schedules the next occurrence of the fired profile's alarm so it repeats weekly.
 */
class FocusProfileReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_PROFILE_START = "com.wifry.focus.PROFILE_START"
        const val ACTION_PROFILE_END = "com.wifry.focus.PROFILE_END"
        const val EXTRA_PROFILE_ID = "EXTRA_PROFILE_ID"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != ACTION_PROFILE_START && action != ACTION_PROFILE_END) return

        val profileId = intent.getStringExtra(EXTRA_PROFILE_ID) ?: return

        val prefs = context.getSharedPreferences(FocusProfileModule.PREFS_NAME, Context.MODE_PRIVATE)
        val json = prefs.getString(FocusProfileModule.KEY_PROFILES, null) ?: return

        try {
            val profiles = JSONArray(json)

            // Compute the union of blocked packages from all currently time-active profiles
            val activeBlocklist = mutableSetOf<String>()
            for (i in 0 until profiles.length()) {
                val p = profiles.getJSONObject(i)
                if (!p.optBoolean("enabled", false)) continue
                if (isProfileCurrentlyActive(p)) {
                    val pkgs = p.optJSONArray("blockedPackages") ?: continue
                    for (j in 0 until pkgs.length()) activeBlocklist.add(pkgs.getString(j))
                }
            }

            if (activeBlocklist.isNotEmpty()) {
                val firewallIntent = Intent(context, LocalFirewallService::class.java).apply {
                    setAction(LocalFirewallService.ACTION_START)
                    putStringArrayListExtra(LocalFirewallService.EXTRA_PACKAGES, ArrayList(activeBlocklist))
                }
                try {
                    ContextCompat.startForegroundService(context, firewallIntent)
                } catch (ignored: Exception) {}
            } else {
                // No profiles active — stop the firewall
                val stopIntent = Intent(context, LocalFirewallService::class.java).apply {
                    setAction(LocalFirewallService.ACTION_STOP)
                }
                context.startService(stopIntent)
            }

            // Re-schedule next occurrence of the triggered profile (weekly recurrence)
            for (i in 0 until profiles.length()) {
                val p = profiles.getJSONObject(i)
                if (p.optString("id") == profileId) {
                    FocusProfileModule.scheduleProfile(context, p)
                    break
                }
            }
        } catch (ignored: Exception) {}
    }

    /**
     * Returns true if the current wall-clock time falls within [profile]'s active window on today's day.
     */
    private fun isProfileCurrentlyActive(profile: org.json.JSONObject): Boolean {
        val activeDays = profile.optJSONArray("activeDays") ?: return false
        val startHour = profile.optInt("startHour", 9)
        val startMinute = profile.optInt("startMinute", 0)
        val endHour = profile.optInt("endHour", 17)
        val endMinute = profile.optInt("endMinute", 0)

        val now = java.util.Calendar.getInstance()
        val todayDow = now.get(java.util.Calendar.DAY_OF_WEEK) - 1 // 0=Sun
        val days = (0 until activeDays.length()).map { activeDays.getInt(it) }.toSet()
        if (todayDow !in days) return false

        val nowMins = now.get(java.util.Calendar.HOUR_OF_DAY) * 60 + now.get(java.util.Calendar.MINUTE)
        val startMins = startHour * 60 + startMinute
        val endMins = endHour * 60 + endMinute

        return nowMins in startMins until endMins
    }
}
