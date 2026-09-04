package com.wifry.firewall

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import com.facebook.react.bridge.*

/**
 * React Native bridge for the WiFry blackhole firewall.
 * Handles Android VPN permission flow and exposes applyBlockRules / stopFirewall to JS.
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
     * Apply firewall rules for the given list of package names.
     * Shows the Android system VPN permission dialog if not already granted.
     */
    @ReactMethod
    fun applyBlockRules(packageList: ReadableArray, promise: Promise) {
        val activity = reactContext.currentActivity ?: run {
            promise.reject("NO_ACTIVITY", "Current activity does not exist")
            return
        }

        val packages = ArrayList<String>()
        for (i in 0 until packageList.size()) {
            packageList.getString(i)?.let { packages.add(it) }
        }

        if (packages.isEmpty()) {
            stopFirewallInternal()
            promise.resolve(true)
            return
        }

        // Check if Android VPN permission has already been granted
        val prepareIntent = VpnService.prepare(activity)
        if (prepareIntent != null) {
            // Need to show the system VPN consent dialog
            vpnPromise = promise
            pendingPackages = packages
            activity.startActivityForResult(prepareIntent, VPN_REQUEST_CODE)
        } else {
            // Already granted — start service immediately
            startServiceWithPackages(packages)
            promise.resolve(true)
        }
    }

    @ReactMethod
    fun stopFirewall(promise: Promise) {
        try {
            stopFirewallInternal()
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("FIREWALL_STOP_ERROR", e.localizedMessage)
        }
    }

    private fun stopFirewallInternal() {
        val intent = Intent(reactContext, LocalFirewallService::class.java).apply {
            action = LocalFirewallService.ACTION_STOP
        }
        reactContext.startService(intent)
    }

    private fun startServiceWithPackages(packages: ArrayList<String>) {
        val intent = Intent(reactContext, LocalFirewallService::class.java).apply {
            action = LocalFirewallService.ACTION_START
            putStringArrayListExtra(LocalFirewallService.EXTRA_PACKAGES, packages)
        }
        reactContext.startForegroundService(intent)
    }

    // Called after the user responds to the VPN permission dialog
    override fun onActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == VPN_REQUEST_CODE) {
            if (resultCode == Activity.RESULT_OK) {
                pendingPackages?.let { startServiceWithPackages(it) }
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
