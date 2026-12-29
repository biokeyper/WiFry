package com.wifry.util

import android.content.Context
import android.util.Log
import com.facebook.react.ReactApplication
import com.facebook.react.bridge.WritableMap

/**
 * Emits DeviceEventEmitter events to the JS layer from services and receivers.
 *
 * Works in both bridge and bridgeless (New Architecture) modes — the previous
 * implementation relied on `catalystInstance`, which is null under bridgeless,
 * so no native→JS events ever reached the UI.
 *
 * No-op when the React runtime is not alive (e.g. process started by BootReceiver).
 */
object RnEvents {
    private const val TAG = "RnEvents"

    fun emit(context: Context, eventName: String, params: WritableMap?) {
        try {
            val reactApp = context.applicationContext as? ReactApplication ?: return
            val reactContext = reactApp.reactHost?.currentReactContext ?: return
            if (!reactContext.hasActiveReactInstance()) return
            reactContext.emitDeviceEvent(eventName, params)
        } catch (e: Exception) {
            Log.d(TAG, "emit($eventName) skipped: ${e.message}")
        }
    }
}
