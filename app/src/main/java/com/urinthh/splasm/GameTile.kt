package com.urinthh.splasm

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Drawable
import android.view.View

/** One slot of the game selector: a cut-corner frame with the game's icon, or an empty slot. */
class GameTile(context: Context, private val icon: Drawable?) : View(context) {

    private val dp = resources.displayMetrics.density
    private val frame = Path()
    private val diamond = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6101013.toInt() }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    var chosen = false
        set(value) {
            field = value
            animate().scaleX(if (value) 1.08f else 1f).scaleY(if (value) 1.08f else 1f).setDuration(160).start()
            invalidate()
        }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val p = 6 * dp
        val cut = 11 * dp
        frame.reset()
        frame.moveTo(p + cut, p)
        frame.lineTo(w - p, p)
        frame.lineTo(w - p, h - p - cut)
        frame.lineTo(w - p - cut, h - p)
        frame.lineTo(p, h - p)
        frame.lineTo(p, p + cut)
        frame.close()
        val r = 6 * dp
        diamond.reset()
        diamond.moveTo(w / 2f, h / 2f - r)
        diamond.lineTo(w / 2f + r, h / 2f)
        diamond.lineTo(w / 2f, h / 2f + r)
        diamond.lineTo(w / 2f - r, h / 2f)
        diamond.close()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPath(frame, fill)
        if (chosen) {
            stroke(canvas, frame, 9f, 0x26FF1A1A)
            stroke(canvas, frame, 5f, 0x55FF1A1A)
            stroke(canvas, frame, 2f, 0xFFFF2A2A.toInt())
        } else {
            stroke(canvas, frame, 1f, if (icon == null) 0x30FFFFFF else 0x66FFFFFF)
        }
        if (icon == null) {
            stroke(canvas, diamond, 1f, 0x55FF2A2A)
        } else {
            val inset = (12 * dp).toInt()
            icon.setBounds(inset, inset, width - inset, height - inset)
            icon.draw(canvas)
        }
    }

    private fun stroke(canvas: Canvas, path: Path, widthDp: Float, color: Int) {
        line.strokeWidth = widthDp * dp
        line.color = color
        canvas.drawPath(path, line)
    }
}
