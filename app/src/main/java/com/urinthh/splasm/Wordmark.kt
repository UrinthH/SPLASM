package com.urinthh.splasm

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator

/** "SPLASM" with a slow red glow, between two blades that point at it. */
class Wordmark(context: Context) : View(context) {

    private val dp = resources.displayMetrics.density
    private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = resources.getFont(R.font.orbitron_black)
        textSize = 38 * resources.displayMetrics.density
        letterSpacing = 0.14f
    }
    private val under = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = resources.getFont(R.font.orbitron_bold)
        textSize = 9 * resources.displayMetrics.density
        letterSpacing = 0.62f
        color = 0xFFFF4A4A.toInt()
    }
    private val blade = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var pulse = 0f

    private val breathe = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1900
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        interpolator = LinearInterpolator()
        addUpdateListener {
            pulse = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        contentDescription = "SPLASM"
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) breathe.start() else breathe.cancel()
    }

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f
        val base = height / 2f + 6 * dp
        // letter spacing also trails the last letter, so nudge right to centre what you see
        val nudge = name.textSize * name.letterSpacing / 2

        name.shader = null
        name.color = 0xFF2A0205.toInt()
        name.setShadowLayer((12 + 8 * pulse) * dp, 0f, 0f, 0xFFFF1A1A.toInt())
        canvas.drawText("SPLASM", x + nudge, base, name)
        // a black edge keeps it sharp over the bright streaks
        name.clearShadowLayer()
        name.style = Paint.Style.STROKE
        name.strokeWidth = 4 * dp
        name.color = 0xFF000000.toInt()
        canvas.drawText("SPLASM", x + nudge, base, name)
        name.style = Paint.Style.FILL
        name.shader = LinearGradient(
            0f, base - name.textSize * 0.75f, 0f, base,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFFFF6A6A.toInt()),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawText("SPLASM", x + nudge, base, name)

        val low = base + 18 * dp
        canvas.drawText("GAME BOOSTER", x + under.textSize * under.letterSpacing / 2, low, under)
        val inner = under.measureText("GAME BOOSTER") / 2 + 8 * dp
        val outer = minOf(width / 2f - 4 * dp, inner + 56 * dp)
        val y = low - under.textSize * 0.36f
        for (side in floatArrayOf(-1f, 1f)) {
            path.reset()
            path.moveTo(x + side * inner, y)
            path.lineTo(x + side * (inner + 7 * dp), y - 2.2f * dp)
            path.lineTo(x + side * outer, y)
            path.lineTo(x + side * (inner + 7 * dp), y + 2.2f * dp)
            path.close()
            blade.shader = LinearGradient(x + side * inner, y, x + side * outer, y, 0xFFFF2A2A.toInt(), 0x00FF2A2A, Shader.TileMode.CLAMP)
            canvas.drawPath(path, blade)
        }
    }
}
