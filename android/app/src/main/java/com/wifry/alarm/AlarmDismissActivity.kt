package com.wifry.alarm

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*

/**
 * Full-screen Activity that displays over the lock screen when a network
 * state alarm is triggered. Wakes the screen and requests keyguard dismissal.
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
        // Keep screen bright
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun buildOverlayUI() {
        val alarmTitle = intent.getStringExtra("ALARM_TITLE") ?: "Network Status Alert"
        val isLost = alarmTitle.contains("Lost", ignoreCase = true)

        // Root container
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(if (isLost) Color.parseColor("#1a0000") else Color.parseColor("#001a00"))
            setPadding(60, 80, 60, 80)
        }

        // Icon label
        val iconText = TextView(this).apply {
            text = if (isLost) "📵" else "✅"
            textSize = 72f
            gravity = Gravity.CENTER
        }

        // Status title
        val titleView = TextView(this).apply {
            text = alarmTitle
            textSize = 26f
            setTextColor(if (isLost) Color.parseColor("#FF4444") else Color.parseColor("#44FF88"))
            gravity = Gravity.CENTER
            setPadding(0, 32, 0, 16)
        }

        // Subtitle
        val subtitleView = TextView(this).apply {
            text = if (isLost)
                "Your internet connection has been lost.\nTap below to dismiss."
            else
                "Internet connection has been restored.\nTap below to dismiss."
            textSize = 15f
            setTextColor(Color.parseColor("#CCCCCC"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 48)
        }

        // Dismiss button
        val dismissBtn = Button(this).apply {
            text = "DISMISS ALARM"
            textSize = 16f
            setTextColor(Color.WHITE)
            setBackgroundColor(if (isLost) Color.parseColor("#CC2222") else Color.parseColor("#226622"))
            setPadding(64, 32, 64, 32)
        }
        dismissBtn.setOnClickListener {
            val dismissIntent = Intent(this, NetworkWatcherService::class.java).apply {
                action = NetworkWatcherService.ACTION_DISMISS
            }
            startService(dismissIntent)
            finish()
        }

        root.addView(iconText)
        root.addView(titleView)
        root.addView(subtitleView)
        root.addView(dismissBtn)
        setContentView(root)
    }

    override fun onBackPressed() {
        // Prevent dismissing with back button — user must tap the dismiss button
    }
}
