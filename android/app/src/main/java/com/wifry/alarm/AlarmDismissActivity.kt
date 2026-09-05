package com.wifry.alarm

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*

/**
 * Full-screen Activity that displays over the lock screen when a network
 * state alarm is triggered. Provides DISMISS and 5-MINUTE SNOOZE controls
 * with modern squircle rounded buttons.
 */
class AlarmDismissActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        turnScreenOnAndBypassKeyguard()
        buildOverlayUI()
    }

    private fun turnScreenOnAndBypassKeyguard() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            keyguardManager.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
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

    private fun buildOverlayUI() {
        val alarmTitle = intent.getStringExtra("ALARM_TITLE") ?: "Network Status Alert"
        val isLost = alarmTitle.contains("Lost", ignoreCase = true)

        // Root container
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(if (isLost) Color.parseColor("#0b1329") else Color.parseColor("#052219"))
            setPadding(40, 60, 40, 60)
        }

        // Icon label
        val iconText = TextView(this).apply {
            text = if (isLost) "📵" else "✅"
            textSize = 64f
            gravity = Gravity.CENTER
        }

        // Status title
        val titleView = TextView(this).apply {
            text = alarmTitle
            textSize = 24f
            setTextColor(if (isLost) Color.parseColor("#FF4444") else Color.parseColor("#00D2FF"))
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 12)
        }

        // Subtitle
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

        // Action Buttons Row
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
        }
        dismissBtn.setOnClickListener {
            val dismissIntent = Intent(this, NetworkWatcherService::class.java).apply {
                action = NetworkWatcherService.ACTION_DISMISS
            }
            startService(dismissIntent)
            finish()
        }

        val snoozeBtn = Button(this).apply {
            text = "💤 SNOOZE (5M)"
            textSize = 14f
            setTextColor(Color.parseColor("#F8FAFC"))
            background = createSquircleBackground(Color.parseColor("#334155"), 20f)
            stateListAnimator = null
            setPadding(40, 24, 40, 24)
        }
        snoozeBtn.setOnClickListener {
            val snoozeIntent = Intent(this, NetworkWatcherService::class.java).apply {
                action = NetworkWatcherService.ACTION_SNOOZE
            }
            startService(snoozeIntent)
            finish()
        }

        btnContainer.addView(dismissBtn)
        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(20, 1)
        }
        btnContainer.addView(spacer)
        btnContainer.addView(snoozeBtn)

        root.addView(iconText)
        root.addView(titleView)
        root.addView(subtitleView)
        root.addView(btnContainer)
        setContentView(root)
    }

    override fun onBackPressed() {
        // Prevent accidental swipe back — user must tap DISMISS or SNOOZE
    }
}
