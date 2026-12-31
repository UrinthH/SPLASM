package com.urinthh.splasm

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import android.view.animation.LinearInterpolator

/** Pointed neon button that follows the diamond shapes of the background. */
class LaunchButton(context: Context) : View(context) {

    private val dp = resources.displayMetrics.density
    private val outer = Path()
    private val inner = Path()
    private val band = Path()
    private val diamond = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    }

    private var title = "OPTIMIZE & LAUNCH"
    private var subtitle = "SEARCHING FOR GAMES"
    private var ready = false
    private var busy = false
    private var phase = 0f

    private val shine = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2600
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        isClickable = true
        isFocusable = true
    }

    fun show(name: String, canLaunch: Boolean) {
        title = "OPTIMIZE & LAUNCH"
        subtitle = name.uppercase()
        ready = canLaunch
        busy = false
        isEnabled = canLaunch
        contentDescription = "$title $name"
        invalidate()
    }

    fun showBusy(label: String) {
        title = label
        busy = true
        isEnabled = false
        invalidate()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) shine.start() else shine.cancel()
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        val s = if (isPressed) 0.95f else 1f
        animate().scaleX(s).scaleY(s).setDuration(90).start()
    }

    private fun hexagon(path: Path, pad: Float) {
        val w = width.toFloat()
        val h = height.toFloat()
        val point = (h / 2 - pad) * 0.9f
        path.reset()
        path.moveTo(pad, h / 2)
        path.lineTo(pad + point, pad)
        path.lineTo(w - pad - point, pad)
        path.lineTo(w - pad, h / 2)
        path.lineTo(w - pad - point, h - pad)
        path.lineTo(pad + point, h - pad)
        path.close()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        hexagon(outer, 8 * dp)
        hexagon(inner, 13 * dp)
        fill.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0xF23A0508.toInt(), 0xF20C0102.toInt(), Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val accent = if (ready) 0xFF2A2A else 0x6E6E76
        canvas.drawPath(outer, fill)

        // a slow light that sweeps across the button
        if (ready) {
            canvas.save()
            canvas.clipPath(outer)
            val x = -w * 0.3f + w * 1.6f * phase * (if (busy) 2f else 1f) % (w * 1.6f)
            band.reset()
            band.moveTo(x, 0f)
            band.lineTo(x + 26 * dp, 0f)
            band.lineTo(x + 26 * dp - h * 0.8f, h)
            band.lineTo(x - h * 0.8f, h)
            band.close()
            solid.color = 0x24FFFFFF
            canvas.drawPath(band, solid)
            canvas.restore()
        }

        stroke(canvas, outer, 11f, accent, 0x18)
        stroke(canvas, outer, 6f, accent, 0x38)
        stroke(canvas, outer, 2f, accent, 0xFF)
        stroke(canvas, inner, 1f, 0xFFFFFF, 0x2E)

        // small diamonds at both ends
        for (cx in floatArrayOf(34 * dp, w - 34 * dp)) {
            val r = 4 * dp
            diamond.reset()
            diamond.moveTo(cx, h / 2 - r)
            diamond.lineTo(cx + r, h / 2)
            diamond.lineTo(cx, h / 2 + r)
            diamond.lineTo(cx - r, h / 2)
            diamond.close()
            solid.color = accent or (0xFF shl 24)
            canvas.drawPath(diamond, solid)
        }

        val room = w - 92 * dp
        fit(title, 15f, 0.14f, room)
        text.color = if (ready) 0xFFFFFFFF.toInt() else 0xFF9A9AA0.toInt()
        canvas.drawText(title, w / 2, h / 2 - 1 * dp, text)
        fit(subtitle, 9.5f, 0.2f, room)
        text.color = if (ready) 0xFFFF7373.toInt() else 0xFF77777D.toInt()
        val short = TextUtils.ellipsize(subtitle, text, room, TextUtils.TruncateAt.END).toString()
        canvas.drawText(short, w / 2, h / 2 + 13 * dp, text)
    }

    private fun fit(value: String, sizeDp: Float, spacing: Float, room: Float) {
        text.letterSpacing = spacing
        text.textSize = sizeDp * dp
        val wide = text.measureText(value)
        if (wide > room) text.textSize = maxOf(text.textSize * room / wide, 8 * dp)
    }

    private fun stroke(canvas: Canvas, path: Path, widthDp: Float, rgb: Int, alpha: Int) {
        line.strokeWidth = widthDp * dp
        line.color = (alpha shl 24) or rgb
        canvas.drawPath(path, line)
    }
}
