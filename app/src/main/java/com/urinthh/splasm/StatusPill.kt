package com.urinthh.splasm

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View

/** The Shizuku connector bar at the bottom of the screen. */
class StatusPill(context: Context) : View(context) {

    private val dp = resources.displayMetrics.density
    private val shape = Path()
    private val dot = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        letterSpacing = 0.14f
    }
    private var label = "SHIZUKU"
    private var color = 0xFF8A8A92.toInt()

    init {
        isClickable = true
        isFocusable = true
    }

    fun show(value: String, dotColor: Int) {
        label = value
        color = dotColor
        contentDescription = value
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val p = dp
        val point = h / 2 - p
        shape.reset()
        shape.moveTo(p, h / 2)
        shape.lineTo(p + point, p)
        shape.lineTo(w - p - point, p)
        shape.lineTo(w - p, h / 2)
        shape.lineTo(w - p - point, h - p)
        shape.lineTo(p + point, h - p)
        shape.close()
        paint.style = Paint.Style.FILL
        paint.color = 0xE60E0E11.toInt()
        canvas.drawPath(shape, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp
        paint.color = (color and 0x00FFFFFF) or (0x99 shl 24)
        canvas.drawPath(shape, paint)

        text.textSize = 10.5f * dp
        val room = w - 56 * dp
        val wide = text.measureText(label)
        if (wide > room) text.textSize *= room / wide
        text.color = 0xFFE8E8EC.toInt()
        canvas.drawText(label, w / 2 + 7 * dp, h / 2 + 3.8f * dp, text)

        val cx = w / 2 - text.measureText(label) / 2 - 3 * dp
        val r = 4 * dp
        dot.reset()
        dot.moveTo(cx, h / 2 - r)
        dot.lineTo(cx + r, h / 2)
        dot.lineTo(cx, h / 2 + r)
        dot.lineTo(cx - r, h / 2)
        dot.close()
        paint.style = Paint.Style.FILL
        paint.color = color
        canvas.drawPath(dot, paint)
    }
}
