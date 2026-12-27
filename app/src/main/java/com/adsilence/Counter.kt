package com.adsilence

import android.animation.ValueAnimator

/** Rolls a pair of numbers up to their new values. [render] puts them on the screen. */
class Counter(private val render: (first: Long, second: Long) -> Unit) {
    private var target: Pair<Long, Long>? = null
    private var animator: ValueAnimator? = null

    fun show(first: Long, second: Long) {
        val next = first to second
        if (next == target) return
        val from = target ?: (0L to 0L)
        target = next
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 600
            addUpdateListener {
                val f = it.animatedFraction
                render(between(from.first, first, f), between(from.second, second, f))
            }
            start()
        }
    }

    /** Stops drawing; the next [show] starts over. */
    fun stop() {
        animator?.cancel()
        target = null
    }

    // Finish on the exact value, which a float could not represent.
    private fun between(from: Long, to: Long, f: Float) = if (f >= 1f) to else from + ((to - from) * f).toLong()
}
