package com.urinthh.splasm

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import java.util.Locale

/** The monitor drawn like a PC game overlay: coloured names, orange numbers, a frametime graph. */
class HudView(context: Context) : View(context) {

    private val dp = resources.displayMetrics.density
    private val pixels = resources.getFont(R.font.jersey10)
    private val big = paint(15.5f)
    private val small = paint(11f)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * resources.displayMetrics.density
        color = 0xFFFFD6E2.toInt()
    }
    private val path = Path()
    private var data = HudData(emptyList(), null, emptyList())

    // columns have fixed widths, so nothing jumps when a number changes
    private val pad = 4 * dp
    private val gap = 7 * dp
    private val rowHeight = 12.5f * dp
    private val graphHeight = 20 * dp
    private val labelWidth = big.measureText("RAM Usage/Process")
    private val valueWidth = big.measureText("0000")
    private val unitWidth = small.measureText("MHz")
    private val firstEnd = pad + labelWidth + gap + valueWidth
    private val secondEnd = firstEnd + unitWidth + gap + valueWidth
    private val fullWidth = secondEnd + unitWidth + pad

    fun show(value: HudData) {
        val resize = value.rows.size != data.rows.size
        data = value
        if (resize) requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = if (data.rows.isEmpty()) 0f else pad * 2 + data.rows.size * rowHeight + rowHeight + graphHeight
        setMeasuredDimension(fullWidth.toInt(), height.toInt())
    }

    override fun onDraw(canvas: Canvas) {
        if (data.rows.isEmpty()) return
        var y = pad + 10 * dp
        for (row in data.rows) {
            text(canvas, row.label, pad, y, big, row.color)
            val tone = if (row.white) 0xFFFFFFFF.toInt() else 0xFFFF9F1C.toInt()
            number(canvas, row.value, row.unit, firstEnd, y, tone)
            if (row.value2.isNotEmpty()) number(canvas, row.value2, row.unit2, secondEnd, y, tone)
            y += rowHeight
        }

        text(canvas, "Frametime (${data.source})", pad, y, small, 0xFFE8709C.toInt())
        data.frametime?.let {
            val value = String.format(Locale.US, "%.1f ms", it)
            text(canvas, value, fullWidth - pad - small.measureText(value), y, small, 0xFFFFFFFF.toInt())
        }
        // taller spikes mean slower frames; the top of the graph is 50 ms
        val bottom = y + graphHeight
        val step = (fullWidth - 2 * pad) / (HudReader.GRAPH_POINTS - 1)
        path.reset()
        data.graph.forEachIndexed { index, milliseconds ->
            val x = pad + index * step
            val height = milliseconds.coerceAtMost(50f) / 50f * (graphHeight - 4 * dp)
            if (index == 0) path.moveTo(x, bottom - height) else path.lineTo(x, bottom - height)
        }
        canvas.drawPath(path, line)
    }

    private fun number(canvas: Canvas, value: String, unit: String, end: Float, y: Float, color: Int) {
        text(canvas, value, end - big.measureText(value), y, big, color)
        text(canvas, unit, end + 1.5f * dp, y - 3 * dp, small, color)
    }

    private fun text(canvas: Canvas, value: String, x: Float, y: Float, paint: Paint, color: Int) {
        paint.color = color
        canvas.drawText(value, x, y, paint)
    }

    private fun paint(size: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = pixels
        textSize = size * dp
        setShadowLayer(1.5f * dp, dp, dp, 0xFF000000.toInt())
    }
}
