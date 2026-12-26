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
 * calm swell. Amber and without waves means that ads are not being blocked although they should
 * be. Honours the system setting that turns animations off.
 */
class PowerView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    /** [halo] and [waves]: how visible they are. Without a halo the waves are noisy. */
    enum class Look(val top: Int, val bottom: Int, val halo: Float, val waves: Float) {
        OFF(R.color.power_off_top, R.color.power_off_bottom, 0f, 1f),
        WARNING(R.color.power_warning_top, R.color.power_warning_bottom, 1f, 0f),
        ON(R.color.power_on_top, R.color.power_on_bottom, 1f, 1f),
    }

    private val disc = Paint(Paint.ANTI_ALIAS_FLAG)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wave = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.power_wave) }
    private val waveAlpha = wave.alpha
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.on_accent)
        textAlign = Paint.Align.CENTER
        textSize = sp(LABEL_SP)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val circle = Path()
    private val swell = Path()

    private var look: Look? = null // unknown until the first call to show
    private var text = ""
    private var detail: String? = null
    private var top = 0
    private var bottom = 0
    private var calm = 0f // 0 = noisy and without a halo, 1 = calm
    private var waves = 0f
    private var time = 0f // seconds of wave motion
    private var lastFrame = 0L
    private var transition: ValueAnimator? = null

    /** [detail] is a smaller second line. Screen readers get [label] only, as it may change every second. */
    fun show(look: Look, label: String, detail: String? = null) {
        if (text != label || this.detail != detail) {
            if (text != label) contentDescription = label
            text = label
            this.detail = detail
            invalidate()
        }
        if (this.look == look) return
        val first = this.look == null
        this.look = look
        transition?.cancel()
        val fromTop = top
        val fromBottom = bottom
        val fromCalm = calm
        val fromWaves = waves
        val toTop = context.getColor(look.top)
        val toBottom = context.getColor(look.bottom)
        fun step(f: Float) {
            top = mix(fromTop, toTop, f)
            bottom = mix(fromBottom, toBottom, f)
            calm = fromCalm + (look.halo - fromCalm) * f
            waves = fromWaves + (look.waves - fromWaves) * f
            updateDisc()
        }
        if (first) return step(1f)
        transition = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900
            interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
            addUpdateListener { step(it.animatedValue as Float) }
            start()
        }
    }

    private fun sp(size: Float) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, resources.displayMetrics)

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

    private val radius get() = min(width, height) / 2f * DISC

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
            top, bottom, Shader.TileMode.CLAMP,
        )
        invalidate()
    }

    private fun mix(from: Int, to: Int, f: Float): Int {
        fun channel(shift: Int): Int {
            val a = from shr shift and 0xff
            val b = to shr shift and 0xff
            return (a + (b - a) * f).toInt() shl shift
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
        halo.color = top
        for (ring in 1..2) {
            halo.alpha = (calm * 64 / ring).toInt()
            canvas.drawCircle(cx, cy, r + room * calm * (ring / 2f) * (0.95f + 0.05f * sin(time * 1.3f - ring)), halo)
        }
        canvas.drawCircle(cx, cy, r, disc)

        canvas.save()
        canvas.clipPath(circle)
        wave.alpha = (waveAlpha * waves).toInt()
        if (wave.alpha > 0) for (layer in 0..2) drawWave(canvas, layer, cx, cy, r)
        canvas.restore()

        val below = detail
        val middle = if (below == null) cy else cy - r * 0.14f
        drawLine(canvas, text, LABEL_SP, cx, middle, r)
        if (below != null) drawLine(canvas, below, DETAIL_SP, cx, cy + r * 0.2f, r)
        if (moving) postInvalidateDelayed(FRAME_MS)
    }

    /** Centred on [y], and smaller if large system fonts would push it out of the circle. */
    private fun drawLine(canvas: Canvas, line: String, size: Float, cx: Float, y: Float, r: Float) {
        label.textSize = sp(size)
        val width = label.measureText(line)
        if (width > r * 1.7f) label.textSize *= r * 1.7f / width
        canvas.drawText(line, cx, y - (label.ascent() + label.descent()) / 2, label)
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
        const val DISC = 176f / 210 // the rest is for the halo
        const val LABEL_SP = 21f
        const val DETAIL_SP = 15f
        const val FRAME_MS = 33L // about 30 frames a second is smooth enough and spares the battery
    }
}
