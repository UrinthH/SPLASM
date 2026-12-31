package com.urinthh.splasm

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View

/** Cut-corner tile on the right that opens the tweaks, mirroring the game slots. */
class TweaksButton(context: Context) : View(context) {

    private val dp = resources.displayMetrics.density
    private val frame = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        letterSpacing = 0.12f
    }

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "Tweaks"
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val p = 6 * dp
        val cut = 11 * dp
        frame.reset()
        frame.moveTo(p, p)
        frame.lineTo(w - p - cut, p)
        frame.lineTo(w - p, p + cut)
        frame.lineTo(w - p, h - p)
        frame.lineTo(p + cut, h - p)
        frame.lineTo(p, h - p - cut)
        frame.close()
        paint.style = Paint.Style.FILL
        paint.color = 0xE6101013.toInt()
        canvas.drawPath(frame, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * dp
        paint.color = 0xCCFF2A2A.toInt()
        canvas.drawPath(frame, paint)

        // three sliders
        paint.strokeWidth = 1.6f * dp
        paint.color = 0xFFFFFFFF.toInt()
        val knobs = floatArrayOf(0.35f, 0.7f, 0.5f)
        for (i in 0..2) {
            val y = 17 * dp + i * 7 * dp
            canvas.drawLine(20 * dp, y, w - 20 * dp, y, paint)
            paint.style = Paint.Style.FILL
            canvas.drawCircle(20 * dp + (w - 40 * dp) * knobs[i], y, 2.6f * dp, paint)
            paint.style = Paint.Style.STROKE
        }
        text.textSize = 8.5f * dp
        text.color = 0xFFFF7373.toInt()
        canvas.drawText("TWEAKS", w / 2, h - 13 * dp, text)
    }
}
