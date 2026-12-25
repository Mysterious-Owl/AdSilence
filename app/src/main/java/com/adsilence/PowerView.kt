package com.adsilence

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.PathInterpolator
import android.widget.Button
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * The main button. Off, its waves are noisy and grey; switching on settles them into a slow,
 * calm swell. Honours the system setting that turns animations off.
 */
class PowerView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val onTop = context.getColor(R.color.power_on_top)
    private val onBottom = context.getColor(R.color.power_on_bottom)
    private val offTop = context.getColor(R.color.power_off_top)
    private val offBottom = context.getColor(R.color.power_off_bottom)

    private val disc = Paint(Paint.ANTI_ALIAS_FLAG)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = onTop }
    private val wave = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.power_wave) }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.on_accent)
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 22f, resources.displayMetrics)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val circle = Path()
    private val swell = Path()

    private var on: Boolean? = null // unknown until the first call to setOn
    private var calm = 0f // 0 = noisy and off, 1 = calm and on
    private var time = 0f // seconds of wave motion
    private var lastFrame = 0L
    private var transition: ValueAnimator? = null

    fun setOn(value: Boolean) {
        if (on == value) return
        val first = on == null
        on = value
        contentDescription = context.getString(if (value) R.string.turn_off else R.string.turn_on)
        transition?.cancel()
        val target = if (value) 1f else 0f
        if (first) {
            calm = target
            updateDisc()
            return
        }
        transition = ValueAnimator.ofFloat(calm, target).apply {
            duration = 900
            interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
            addUpdateListener {
                calm = it.animatedValue as Float
                updateDisc()
            }
            start()
        }
    }

    override fun performClick(): Boolean {
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        return super.performClick()
    }

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        val scale = if (pressed) 0.95f else 1f
        animate().scaleX(scale).scaleY(scale).setDuration(180).start()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
    }

    override fun onDetachedFromWindow() {
        transition?.end()
        super.onDetachedFromWindow()
    }

    private val radius get() = min(width, height) / 2f * 0.8f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        circle.reset()
        circle.addCircle(w / 2f, h / 2f, radius, Path.Direction.CW)
        updateDisc()
    }

    private fun updateDisc() {
        if (width == 0) return
        val cy = height / 2f
        disc.shader = LinearGradient(
            0f, cy - radius, 0f, cy + radius,
            mix(offTop, onTop), mix(offBottom, onBottom), Shader.TileMode.CLAMP,
        )
        invalidate()
    }

    private fun mix(from: Int, to: Int): Int {
        fun channel(shift: Int): Int {
            val a = from shr shift and 0xff
            val b = to shr shift and 0xff
            return (a + (b - a) * calm).toInt() shl shift
        }
        return channel(24) or channel(16) or channel(8) or channel(0)
    }

    override fun onDraw(canvas: Canvas) {
        val moving = ValueAnimator.areAnimatorsEnabled()
        val now = System.nanoTime()
        if (moving && lastFrame != 0L) time += min((now - lastFrame) / 1e9f, 0.05f)
        lastFrame = now

        val cx = width / 2f
        val cy = height / 2f
        val r = radius
        val room = min(width, height) / 2f - r
        for (ring in 1..2) {
            halo.alpha = (calm * 46 / ring).toInt()
            canvas.drawCircle(cx, cy, r + room * calm * (ring / 2f) * (0.86f + 0.14f * sin(time * 1.3f - ring)), halo)
        }
        canvas.drawCircle(cx, cy, r, disc)

        canvas.save()
        canvas.clipPath(circle)
        for (layer in 0..2) drawWave(canvas, layer, cx, cy, r)
        canvas.restore()

        val text = contentDescription ?: ""
        canvas.drawText(text, 0, text.length, cx, cy - (label.ascent() + label.descent()) / 2, label)
        if (moving) postInvalidateDelayed(FRAME_MS)
    }

    private fun drawWave(canvas: Canvas, layer: Int, cx: Float, cy: Float, r: Float) {
        val base = cy + r * (0.34f + 0.2f * layer)
        val phase = time * (0.9f + 0.35f * layer) + layer * 2.1f
        val noise = 1 - calm
        swell.rewind()
        swell.moveTo(cx - r, cy + r)
        for (i in 0..STEPS) {
            val x = i / STEPS.toFloat()
            val a = x * 2 * PI.toFloat()
            val y = 0.07f * sin(a + phase) +
                noise * (0.08f * sin(a * 3 - phase * 2.3f) + 0.05f * sin(a * 7 + phase * 3.1f))
            swell.lineTo(cx - r + 2 * r * x, base + r * y)
        }
        swell.lineTo(cx + r, cy + r)
        swell.close()
        canvas.drawPath(swell, wave)
    }

    private companion object {
        const val STEPS = 56
        const val FRAME_MS = 33L // about 30 frames a second is smooth enough and spares the battery
    }
}
