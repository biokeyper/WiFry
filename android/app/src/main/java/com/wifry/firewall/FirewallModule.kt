package com.wifry.firewall

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import com.facebook.react.bridge.*

/**
 * React Native bridge for the WiFry blackhole firewall.
 * Handles the Android VPN consent flow and exposes rule/status methods to JS.
 */
class FirewallModule(private val reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext), ActivityEventListener {

    private var vpnPromise: Promise? = null
    private var pendingPackages: ArrayList<String>? = null

    init {
        reactContext.addActivityEventListener(this)
    }

    override fun getName(): String = "FirewallModule"

    /**
     * Set the manual blocklist and turn the tunnel on.
     * Shows the Android system VPN consent dialog if it hasn't been granted yet.
     */
    @ReactMethod
    fun applyBlockRules(packageList: ReadableArray, promise: Promise) {
        val packages = ArrayList<String>()
        for (i in 0 until packageList.size()) {
            packageList.getString(i)?.let { packages.add(it) }
        }

        if (packages.isEmpty()) {
            FirewallController.setManual(reactContext, false, packages)
            FirewallController.sync(reactContext)
            promise.resolve(true)
            return
        }

        val prepareIntent = try {
            VpnService.prepare(reactContext)
        } catch (e: Exception) {
            promise.reject("VPN_UNAVAILABLE", e.localizedMessage ?: "VPN not supported on this device")
            return
        }

        if (prepareIntent == null) {
            startWithPackages(packages)
            promise.resolve(true)
            return
        }

        val activity = reactContext.currentActivity ?: run {
            promise.reject("NO_ACTIVITY", "Current activity does not exist")
            return
        }
        vpnPromise = promise
        pendingPackages = packages
        try {
            activity.startActivityForResult(prepareIntent, VPN_REQUEST_CODE)
        } catch (e: Exception) {
            vpnPromise = null
            pendingPackages = null
            promise.reject("VPN_UNAVAILABLE", e.localizedMessage ?: "Unable to show VPN consent dialog")
        }
    }

    /** Turn the manual tunnel off. Focus-profile rules (if any are active) stay in force. */
    @ReactMethod
    fun stopFirewall(promise: Promise) {
        try {
            FirewallController.setManual(reactContext, false, null)
            FirewallController.sync(reactContext)
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("FIREWALL_STOP_ERROR", e.localizedMessage)
        }
    }

    /**
     * Self-heal: re-apply persisted rules if the tunnel should be up but isn't
     * (e.g. OEM blocked the boot receiver, process was killed). Idempotent.
     */
    @ReactMethod
    fun syncFirewall(promise: Promise) {
        try {
            promise.resolve(FirewallController.sync(reactContext))
        } catch (e: Exception) {
            promise.reject("FIREWALL_SYNC_ERROR", e.localizedMessage)
        }
    }

    /** Live status straight from the service — the UI must never infer this from its own storage. */
    @ReactMethod
    fun getFirewallStatus(promise: Promise) {
        try {
            val map = Arguments.createMap().apply {
                putBoolean("running", LocalFirewallService.isRunning)
                putBoolean("manualEnabled", FirewallController.isManualEnabled(reactContext))
                putArray("activePackages", Arguments.fromList(LocalFirewallService.activePackages.toList()))
                putArray("manualPackages", Arguments.fromList(FirewallController.manualPackages(reactContext).toList()))
                putBoolean(
                    "vpnPrepared",
                    FirewallController.checkVpnReadiness(reactContext) == FirewallController.VpnReadiness.READY
                )
            }
            promise.resolve(map)
        } catch (e: Exception) {
            promise.reject("FIREWALL_STATUS_ERROR", e.localizedMessage)
        }
    }

    private fun startWithPackages(packages: ArrayList<String>) {
        FirewallController.setManual(reactContext, true, packages)
        FirewallController.sync(reactContext, userInitiated = true)
    }

    // Called after the user responds to the VPN consent dialog
    override fun onActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == VPN_REQUEST_CODE) {
            if (resultCode == Activity.RESULT_OK) {
                pendingPackages?.let { startWithPackages(it) }
                vpnPromise?.resolve(true)
            } else {
                vpnPromise?.reject("VPN_REJECTED", "User denied VPN permission")
            }
            vpnPromise = null
            pendingPackages = null
        }
    }

    override fun onNewIntent(intent: Intent) {}

    companion object {
        private const val VPN_REQUEST_CODE = 2048
    }
}
