package com.wifry

import com.facebook.react.ReactPackage
import com.facebook.react.bridge.NativeModule
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.uimanager.ViewManager
import com.wifry.alarm.ConnectionMonitorModule
import com.wifry.firewall.FirewallModule
import com.wifry.focus.FocusProfileModule
import com.wifry.inventory.AppInventoryModule
import com.wifry.permission.PermissionModule

/**
 * Registers all WiFry native modules with the React Native runtime.
 */
class WiFryPackage : ReactPackage {
    @Suppress("OVERRIDE_DEPRECATION")
    override fun createNativeModules(reactContext: ReactApplicationContext): List<NativeModule> =
        listOf(
            FirewallModule(reactContext),
            ConnectionMonitorModule(reactContext),
            AppInventoryModule(reactContext),
            PermissionModule(reactContext),
            FocusProfileModule(reactContext)
        )

    override fun createViewManagers(reactContext: ReactApplicationContext): List<ViewManager<*, *>> =
        emptyList()
}

