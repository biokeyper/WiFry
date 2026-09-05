package com.wifry.inventory

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import com.facebook.react.bridge.*
import java.io.File
import java.io.FileOutputStream

/**
 * Queries installed applications and returns metadata including:
 * - packageName, appName, isSystemApp
 * - isGame (detected via ApplicationInfo.CATEGORY_GAME for Game Sanctuary mode)
 * - iconBase64 (file:// URI to a 48×48 PNG in the app cache dir)
 *
 * Icons are cached on disk so repeated calls (tab switch, pull-to-refresh) are instant.
 * Using file:// URIs avoids base64 encoding/decoding overhead and reduces bridge payload size.
 */
class AppInventoryModule(private val reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext) {

    override fun getName(): String = "AppInventoryModule"

    private val iconCacheDir: File by lazy {
        File(reactContext.cacheDir, "wifry_icons").also { it.mkdirs() }
    }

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

                    val iconUri = getOrCacheIcon(pm, app)

                    val item = Arguments.createMap().apply {
                        putString("packageName", app.packageName)
                        putString("appName", pm.getApplicationLabel(app).toString())
                        putBoolean("isSystemApp", isSystem)
                        putBoolean("isGame", isGame)
                        putString("iconBase64", iconUri) // field name kept for JS compat; now a file:// URI
                    }
                    result.pushMap(item)
                }
                promise.resolve(result)
            } catch (e: Exception) {
                promise.reject("INVENTORY_ERROR", e.localizedMessage)
            }
        }.start()
    }

    /**
     * Returns a cached file:// URI for the icon. Writes the PNG on first call,
     * subsequent calls hit the disk cache immediately.
     */
    private fun getOrCacheIcon(pm: PackageManager, app: ApplicationInfo): String {
        val cacheFile = File(iconCacheDir, "${app.packageName}.png")
        if (!cacheFile.exists()) {
            try {
                val drawable = app.loadIcon(pm)
                val bitmap = drawableToBitmap(drawable, 48)
                FileOutputStream(cacheFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 85, out)
                }
                bitmap.recycle()
            } catch (e: Exception) {
                // Return empty string on failure; caller handles gracefully
                return ""
            }
        }
        return "file://${cacheFile.absolutePath}"
    }

    /**
     * Convert any Drawable to a Bitmap scaled to [sizeDp]×[sizeDp] device pixels.
     * Using 48px which renders sharply at mdpi–xxxhdpi without excess memory.
     */
    private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            return Bitmap.createScaledBitmap(drawable.bitmap, sizePx, sizePx, true)
        }
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bmp
    }
}
