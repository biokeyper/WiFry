package com.wifry.alarm

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.lang.ref.WeakReference

/**
 * Full-screen Activity that displays over the lock screen when a network
 * state alarm is triggered. Provides DISMISS and 5-MINUTE SNOOZE controls.
 *
 * Shown *over* the keyguard without dismissing it: the old implementation called
 * requestDismissKeyguard(), which on a PIN/pattern-locked phone pops the unlock
 * screen instead of the alarm — the "must unlock first" symptom.
 *
 * Declared singleInstance + own task so repeated alarms re-use one window.
 */
class AlarmDismissActivity : Activity() {

    companion object {
        const val EXTRA_TITLE = "ALARM_TITLE"
        const val EXTRA_IS_LOST = "ALARM_IS_LOST"

        @Volatile
        private var current: WeakReference<AlarmDismissActivity>? = null

        /** Close the overlay if it is on screen (called by the service on dismiss/snooze/timeout). */
        fun finishIfShowing() {
            Handler(Looper.getMainLooper()).post {
                current?.get()?.let { if (!it.isFinishing) it.finishAndRemoveTask() }
            }
        }
    }

    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = WeakReference(this)
        showOverKeyguard()
        // targetSdk 36 enables predictive back by default, which bypasses onBackPressed().
        // Register a no-op callback so Back still can't dismiss the alarm silently.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) { /* swallow back — user must tap DISMISS or SNOOZE */ }
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        drawEdgeToEdge()
        setContentView(root)
        render(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        render(intent)
    }

    override fun onDestroy() {
        if (current?.get() === this) current = null
        super.onDestroy()
    }

    /**
     * Android 15+ always draws the alarm behind the system bars; do the same on older versions
     * and keep the text and buttons clear of the bars and any camera cutout.
     */
    private fun drawEdgeToEdge() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(40 + bars.left, 60 + bars.top, 40 + bars.right, 60 + bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

    private fun showOverKeyguard() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun createSquircleBackground(colorInt: Int, cornerRadiusDp: Float = 20f): GradientDrawable {
        val density = resources.displayMetrics.density
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusDp * density
            setColor(colorInt)
        }
    }

    private fun render(intent: Intent?) {
        val alarmTitle = intent?.getStringExtra(EXTRA_TITLE) ?: "Network Status Alert"
        val isLost = intent?.getBooleanExtra(EXTRA_IS_LOST, alarmTitle.contains("Lost", ignoreCase = true))
            ?: alarmTitle.contains("Lost", ignoreCase = true)

        root.removeAllViews()
        root.setBackgroundColor(if (isLost) Color.parseColor("#0b1329") else Color.parseColor("#052219"))

        val iconText = TextView(this).apply {
            text = if (isLost) "📵" else "✅"
            textSize = 64f
            gravity = Gravity.CENTER
        }

        val titleView = TextView(this).apply {
            text = alarmTitle
            textSize = 24f
            setTextColor(if (isLost) Color.parseColor("#FF4444") else Color.parseColor("#00D2FF"))
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 12)
        }

        val subtitleView = TextView(this).apply {
            text = if (isLost)
                "Internet connection was lost.\nTap DISMISS or SNOOZE to acknowledge."
            else
                "Internet connection was restored.\nTap DISMISS or SNOOZE to acknowledge."
            textSize = 14f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 36)
        }

        val btnContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val dismissColor = if (isLost) Color.parseColor("#DC2626") else Color.parseColor("#16A34A")
        val dismissBtn = Button(this).apply {
            text = "🔕 DISMISS"
            textSize = 14f
            setTextColor(Color.WHITE)
            background = createSquircleBackground(dismissColor, 20f)
            stateListAnimator = null
            setPadding(40, 24, 40, 24)
            setOnClickListener {
                sendServiceAction(NetworkWatcherService.ACTION_DISMISS)
                finishAndRemoveTask()
            }
        }

        val snoozeBtn = Button(this).apply {
            text = "💤 SNOOZE (5M)"
            textSize = 14f
            setTextColor(Color.parseColor("#F8FAFC"))
            background = createSquircleBackground(Color.parseColor("#334155"), 20f)
            stateListAnimator = null
            setPadding(40, 24, 40, 24)
            setOnClickListener {
                sendServiceAction(NetworkWatcherService.ACTION_SNOOZE)
                finishAndRemoveTask()
            }
        }

        btnContainer.addView(dismissBtn)
        btnContainer.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(20, 1) })
        btnContainer.addView(snoozeBtn)

        root.addView(iconText)
        root.addView(titleView)
        root.addView(subtitleView)
        root.addView(btnContainer)
    }

    private fun sendServiceAction(action: String) {
        val intent = Intent(this, NetworkWatcherService::class.java).setAction(action)
        try {
            startService(intent)
        } catch (e: Exception) {
            try { ContextCompat.startForegroundService(this, intent) } catch (ignored: Exception) {}
        }
    }

    @Deprecated("Back is intentionally swallowed — user must tap DISMISS or SNOOZE")
    override fun onBackPressed() {
        // Prevent accidental swipe back
    }
}
