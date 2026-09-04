package com.wifry.inventory

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.Base64
import com.facebook.react.bridge.*
import java.io.ByteArrayOutputStream

/**
 * Queries installed applications and returns metadata including:
 * - packageName, appName, isSystemApp
 * - isGame (detected via ApplicationInfo.CATEGORY_GAME for Game Sanctuary mode)
 * - iconBase64 (PNG encoded as data URI for display in React Native Image)
 */
class AppInventoryModule(private val reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext) {

    override fun getName(): String = "AppInventoryModule"

    @ReactMethod
    fun getInstalledApplications(includeSystemApps: Boolean, promise: Promise) {
        Thread {
            try {
                val pm = reactContext.packageManager
                val packages = pm.getInstalledApplications(PackageManager.GET_META_DATA)
                val result = Arguments.createArray()

                for (app in packages) {
                    val isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    if (!includeSystemApps && isSystem) continue
                    // Skip WiFry itself
                    if (app.packageName == reactContext.packageName) continue

                    val isGame = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        app.category == ApplicationInfo.CATEGORY_GAME
                    } else {
                        @Suppress("DEPRECATION")
                        (app.flags and ApplicationInfo.FLAG_IS_GAME) != 0
                    }

                    val item = Arguments.createMap().apply {
                        putString("packageName", app.packageName)
                        putString("appName", pm.getApplicationLabel(app).toString())
                        putBoolean("isSystemApp", isSystem)
                        putBoolean("isGame", isGame)
                        putString("iconBase64", drawableToBase64(app.loadIcon(pm)))
                    }
                    result.pushMap(item)
                }
                promise.resolve(result)
            } catch (e: Exception) {
                promise.reject("INVENTORY_ERROR", e.localizedMessage)
            }
        }.start()
    }

    private fun drawableToBase64(drawable: Drawable): String {
        val bitmap = if (drawable is BitmapDrawable && drawable.bitmap != null) {
            drawable.bitmap
        } else {
            val w = drawable.intrinsicWidth.coerceAtLeast(1)
            val h = drawable.intrinsicHeight.coerceAtLeast(1)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            bmp
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 85, out)
        return "data:image/png;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
