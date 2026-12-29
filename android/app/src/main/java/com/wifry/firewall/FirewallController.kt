package com.wifry.firewall

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.util.Log
import androidx.core.content.ContextCompat
import com.wifry.focus.FocusProfileModule

/**
 * Single source of truth for *what the firewall should be doing right now*.
 *
 * Two independent inputs feed the tunnel:
 *   • the user's manual blocklist (Dashboard toggles / Game Sanctuary), gated by [KEY_MANUAL_ENABLED]
 *   • the union of every Focus Profile whose time window is active
 *
 * [sync] recomputes the effective set and brings [LocalFirewallService] in line with it.
 * It is idempotent and safe to call from the UI, BootReceiver, FocusProfileReceiver,
 * or the service's own restart paths.
 */
object FirewallController {
    enum class VpnReadiness { READY, NO_CONSENT, OTHER_VPN_ACTIVE }

    const val PREFS_NAME = "wifry_prefs"
    const val KEY_MANUAL_ENABLED = "manual_firewall_enabled"
    const val KEY_MANUAL_PACKAGES = "manual_blocked_packages"

    /** Legacy keys — now record the last *effective* tunnel state (used for migration + diagnostics). */
    const val KEY_FIREWALL_ENABLED = "firewall_enabled"
    const val KEY_BLOCKED_PACKAGES = "blocked_packages"

    private const val TAG = "FirewallController"

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isManualEnabled(context: Context): Boolean {
        val p = prefs(context)
        if (!p.contains(KEY_MANUAL_ENABLED)) {
            // One-time migration from the pre-controller layout.
            val legacyEnabled = p.getBoolean(KEY_FIREWALL_ENABLED, false)
            val legacyPkgs = p.getStringSet(KEY_BLOCKED_PACKAGES, null) ?: emptySet()
            p.edit()
                .putBoolean(KEY_MANUAL_ENABLED, legacyEnabled && legacyPkgs.isNotEmpty())
                .putStringSet(KEY_MANUAL_PACKAGES, HashSet(legacyPkgs))
                .commit()
        }
        return p.getBoolean(KEY_MANUAL_ENABLED, false)
    }

    fun manualPackages(context: Context): Set<String> =
        HashSet(prefs(context).getStringSet(KEY_MANUAL_PACKAGES, null) ?: emptySet())

    /** Persist the manual rule set. Uses commit() so a service started right after sees it. */
    fun setManual(context: Context, enabled: Boolean, packages: Collection<String>?) {
        val editor = prefs(context).edit().putBoolean(KEY_MANUAL_ENABLED, enabled)
        if (packages != null) editor.putStringSet(KEY_MANUAL_PACKAGES, HashSet(packages))
        editor.commit()
    }

    fun recordEffectiveState(context: Context, running: Boolean, packages: Set<String>) {
        prefs(context).edit()
            .putBoolean(KEY_FIREWALL_ENABLED, running)
            .putStringSet(KEY_BLOCKED_PACKAGES, HashSet(packages))
            .apply()
    }

    /** Manual blocklist (if enabled) ∪ blocklists of all currently-active focus profiles. */
    fun effectivePackages(context: Context): Set<String> {
        val result = HashSet<String>()
        if (isManualEnabled(context)) result.addAll(manualPackages(context))
        result.addAll(FocusProfileModule.activeBlocklist(context))
        return result
    }

    /**
     * Make sure establish() is allowed. Android forgets which app is prepared on every reboot,
     * so [VpnService.prepare] is required even when the user consented long ago.
     *
     * prepare() also disconnects any other VPN if we have consent, so it must not be reached
     * from background or status paths while another VPN is in use. Pass [mayReplaceOtherVpn]
     * only when the user has just asked for WiFry's tunnel.
     */
    fun checkVpnReadiness(context: Context, mayReplaceOtherVpn: Boolean = false): VpnReadiness = when {
        !mayReplaceOtherVpn && isOtherVpnActive(context) -> VpnReadiness.OTHER_VPN_ACTIVE
        VpnService.prepare(context) != null -> VpnReadiness.NO_CONSENT
        else -> VpnReadiness.READY
    }

    private fun isOtherVpnActive(context: Context): Boolean {
        if (LocalFirewallService.isRunning) return false
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@any false
            // Our own network can linger briefly after the process was killed. Recognise it by
            // address, because NetworkCapabilities.getOwnerUid() needs Android 11.
            val isOurs = cm.getLinkProperties(network)?.linkAddresses.orEmpty()
                .any { it.address.hostAddress == LocalFirewallService.TUN_ADDRESS }
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && !isOurs
        }
    }

    /**
     * Bring the tunnel in line with the current effective rule set.
     * Starts the foreground service when there is something to block, stops it otherwise.
     * @param userInitiated the user just switched the tunnel on, so it may replace another VPN.
     * @return false only if the system refused to start the service.
     */
    fun sync(context: Context, userInitiated: Boolean = false): Boolean {
        val app = context.applicationContext
        val effective = effectivePackages(app)
        if (effective.isNotEmpty()) {
            FirewallWatchdogReceiver.arm(app)
            return try {
                val intent = Intent(app, LocalFirewallService::class.java)
                    .setAction(LocalFirewallService.ACTION_SYNC)
                    .putExtra(LocalFirewallService.EXTRA_USER_INITIATED, userInitiated)
                ContextCompat.startForegroundService(app, intent)
                true
            } catch (e: Exception) {
                Log.w(TAG, "startForegroundService rejected", e)
                false
            }
        }
        FirewallWatchdogReceiver.cancel(app)
        if (LocalFirewallService.isRunning) {
            val stop = Intent(app, LocalFirewallService::class.java)
                .setAction(LocalFirewallService.ACTION_STOP)
            try {
                app.startService(stop)
            } catch (e: Exception) {
                // Background start restriction — the FGS path always works for a running FGS.
                try {
                    ContextCompat.startForegroundService(app, stop)
                } catch (e2: Exception) {
                    Log.w(TAG, "stop rejected", e2)
                    return false
                }
            }
        }
        return true
    }
}
