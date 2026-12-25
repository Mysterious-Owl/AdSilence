package com.adsilence

import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.SeekBar
import android.widget.TextView

/** The blocking strength slider on the main screen. [onApplied] runs after a new choice took effect. */
class StrengthControl(private val screen: Activity, private val onApplied: () -> Unit) {
    private val slider = screen.findViewById<SeekBar>(R.id.strength)
    private val title = screen.findViewById<TextView>(R.id.strength_title)
    private val detail = screen.findViewById<TextView>(R.id.strength_detail)
    private val handler = Handler(Looper.getMainLooper())
    private val apply = Runnable { applyNow() }

    init {
        slider.max = Strength.entries.size - 1
        sync()
        describe()
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                describe()
                if (!fromUser) return
                // Wait for the slider to settle: each change may download a list.
                handler.removeCallbacks(apply)
                handler.postDelayed(apply, 800)
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
    }

    /** Shows the current setting, which the widget can change too. */
    fun sync() {
        slider.progress = Prefs(screen).strength.ordinal
    }

    fun applyNow() {
        handler.removeCallbacks(apply)
        val prefs = Prefs(screen)
        if (chosen == prefs.strength) return
        prefs.strength = chosen
        ListUpdater.updateInBackground(screen)
        onApplied()
    }

    private val chosen get() = Strength.entries[slider.progress]

    private fun describe() {
        val name = screen.getString(chosen.title)
        title.text = screen.getString(R.string.strength_is, name)
        detail.setText(chosen.detail)
        if (Build.VERSION.SDK_INT >= 30) slider.stateDescription = name
    }
}
