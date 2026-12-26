package com.adsilence

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Button

/** Asks how long to pause. The main screen, widget and notification all open this one. */
class PauseActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AdVpnService.running && AdVpnService.pausedUntil == 0L) {
            QuickControls.refresh(this) // whatever offered to pause was out of date
            return finish()
        }
        setContentView(R.layout.pause)
        onClick(R.id.outside) { finish() }
        // The sheet reaches the bottom edge, behind the navigation bar.
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        findViewById<View>(R.id.sheet).setOnApplyWindowInsetsListener { sheet, insets ->
            @Suppress("DEPRECATION")
            sheet.setPadding(0, 0, 0, insets.systemWindowInsetBottom)
            insets
        }
        val choices = findViewById<ViewGroup>(R.id.choices)
        for (length in PauseLength.entries) {
            val button = layoutInflater.inflate(R.layout.pause_choice, choices, false) as Button
            button.setText(length.title)
            button.setOnClickListener {
                AdVpnService.pause(this, length)
                finish()
            }
            choices.addView(button)
        }
    }
}
