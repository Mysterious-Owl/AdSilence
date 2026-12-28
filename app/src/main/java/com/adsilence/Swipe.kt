package com.adsilence

import android.animation.ValueAnimator
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs

/**
 * Sliding sideways over [page] moves to the next (1) or previous (-1) one. The page follows the
 * finger, and barely moves where there is no further one.
 */
class Swipe(private val page: View, private val canMove: (Int) -> Boolean, private val move: (Int) -> Unit) {
    private val slop = ViewConfiguration.get(page.context).scaledTouchSlop
    private val fling = 500 * page.resources.displayMetrics.density
    private var speed: VelocityTracker? = null
    private var x = 0f
    private var y = 0f
    private var watching = false
    private var dragging = false

    /** True for the event that turned a touch into a swipe. */
    var justStarted = false
        private set

    /** True when the event belongs to a swipe, so nothing else should see it. */
    fun handle(event: MotionEvent): Boolean {
        justStarted = false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x = event.rawX
                y = event.rawY
                dragging = false
                watching = true
                speed?.recycle()
                speed = VelocityTracker.obtain()
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (!dragging) watching = false
        }
        if (!watching) return false
        val dx = event.rawX - x
        val dy = event.rawY - y
        speed?.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) {
                    if (abs(dy) > slop && abs(dy) >= abs(dx)) watching = false // scrolling the list
                    if (abs(dx) < slop * 1.5f || abs(dx) < abs(dy) * 1.5f) return false
                    dragging = true
                    justStarted = true
                    x = event.rawX
                    page.animate().cancel()
                    return true
                }
                page.translationX = if (canMove(step(dx))) dx else dx / 5
                page.alpha = 1 - 0.5f * abs(page.translationX) / page.width
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                watching = false
                if (!dragging) return false
                speed?.computeCurrentVelocity(1000)
                val v = speed?.xVelocity ?: 0f
                val far = abs(dx) > page.width / 4 || abs(v) > fling && v * dx > 0
                if (event.actionMasked == MotionEvent.ACTION_UP && far && canMove(step(dx))) change(dx) else settle()
            }
        }
        return dragging
    }

    private fun step(dx: Float) = if ((dx < 0) == (page.layoutDirection == View.LAYOUT_DIRECTION_LTR)) 1 else -1

    private fun change(dx: Float) {
        val side = if (dx < 0) -1f else 1f
        if (!ValueAnimator.areAnimatorsEnabled()) {
            move(step(dx))
            return settle()
        }
        page.animate().translationX(side * page.width).alpha(0f).setDuration(120).withEndAction {
            move(step(dx))
            page.translationX = -side * page.width / 3
            settle()
        }
    }

    private fun settle() {
        page.animate().translationX(0f).alpha(1f).setDuration(200).setInterpolator(DecelerateInterpolator()).withEndAction(null)
    }
}
