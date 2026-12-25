package com.adsilence

import android.animation.ValueAnimator
import android.widget.TextView

/** Rolls a number up to its new value. */
class Counter(private val view: TextView) {
    private var target = -1L
    private var animator: ValueAnimator? = null

    fun show(value: Long) {
        if (value == target) return
        val from = target.coerceAtLeast(0)
        target = value
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 600
            addUpdateListener {
                // Finish on the exact value, which a float could not represent.
                val f = it.animatedFraction
                view.text = formatNumber(if (f >= 1f) value else from + ((value - from) * f).toLong())
            }
            start()
        }
    }
}
