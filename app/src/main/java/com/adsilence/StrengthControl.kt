package com.adsilence

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.widget.RadioGroup

/** The blocking strength buttons on the main screen. [onApplied] runs after a new choice took effect. */
class StrengthControl(private val screen: Activity, private val onApplied: () -> Unit) {
    private val buttons = screen.findViewById<RadioGroup>(R.id.strength)
    private val handler = Handler(Looper.getMainLooper())
    private val apply = Runnable { applyNow() }

    init {
        sync()
        describe()
        buttons.setOnCheckedChangeListener { _, _ ->
            describe()
            // Wait for the choice to settle: each change may download a list.
            handler.removeCallbacks(apply)
            handler.postDelayed(apply, 800)
        }
    }

    /** Shows the current setting, which the widget can change too. */
    fun sync() = buttons.check(IDS[Prefs(screen).strength.ordinal])

    fun applyNow() {
        handler.removeCallbacks(apply)
        val prefs = Prefs(screen)
        if (chosen == prefs.strength) return
        prefs.strength = chosen
        QuickControls.refresh(screen)
        ListUpdater.updateInBackground(screen)
        onApplied()
    }

    private val chosen get() = Strength.entries[IDS.indexOf(buttons.checkedRadioButtonId)]

    private fun describe() = screen.setText(R.id.strength_detail, screen.getString(chosen.detail))

    private companion object {
        val IDS = listOf(R.id.relaxed, R.id.balanced, R.id.strong, R.id.maximum)
    }
}
