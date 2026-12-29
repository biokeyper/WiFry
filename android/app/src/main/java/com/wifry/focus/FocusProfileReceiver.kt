package com.wifry.focus

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.wifry.firewall.FirewallController
import org.json.JSONArray

/**
 * AlarmManager BroadcastReceiver that fires at Focus Profile start/end boundaries.
 *
 * On either boundary it asks [FirewallController] to resync: the controller merges every
 * currently-active profile with the user's manual blocklist, so a profile ending never
 * silently switches off a firewall the user turned on by hand (and vice-versa).
 *
 * Also re-schedules the next occurrence of the fired profile's alarm so it repeats weekly.
 */
class FocusProfileReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_PROFILE_START = "com.wifry.focus.PROFILE_START"
        const val ACTION_PROFILE_END = "com.wifry.focus.PROFILE_END"
        const val EXTRA_PROFILE_ID = "EXTRA_PROFILE_ID"
        private const val TAG = "FocusProfileReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != ACTION_PROFILE_START && action != ACTION_PROFILE_END) return
        val profileId = intent.getStringExtra(EXTRA_PROFILE_ID) ?: return

        FirewallController.sync(context)

        // Re-schedule next occurrence of the triggered profile (weekly recurrence)
        try {
            val prefs = context.getSharedPreferences(FocusProfileModule.PREFS_NAME, Context.MODE_PRIVATE)
            val json = prefs.getString(FocusProfileModule.KEY_PROFILES, null) ?: return
            val profiles = JSONArray(json)
            for (i in 0 until profiles.length()) {
                val p = profiles.getJSONObject(i)
                if (p.optString("id") == profileId) {
                    FocusProfileModule.scheduleProfile(context, p)
                    break
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "reschedule failed", e)
        }
    }
}
