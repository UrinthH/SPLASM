package com.urinthh.splasm

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/** Card background with two cut corners, matching the game slots. */
class CutCorner(private val dp: Float) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var pressed = false

    var active = false
        set(value) {
            field = value
            invalidateSelf()
        }

    override fun draw(canvas: Canvas) {
        val l = bounds.left + dp
        val t = bounds.top + dp
        val r = bounds.right - dp
        val b = bounds.bottom - dp
        val cut = 12 * dp
        path.reset()
        path.moveTo(l + cut, t)
        path.lineTo(r, t)
        path.lineTo(r, b - cut)
        path.lineTo(r - cut, b)
        path.lineTo(l, b)
        path.lineTo(l, t + cut)
        path.close()
        paint.style = Paint.Style.FILL
        paint.color = if (pressed) 0xF22A070A.toInt() else if (active) 0xEB1D0609.toInt() else 0xE00E0E11.toInt()
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (if (active) 1.8f else 1f) * dp
        paint.color = if (active) 0xFFFF2A2A.toInt() else 0x66FF2A2A
        canvas.drawPath(path, paint)
    }

    override fun isStateful() = true

    override fun onStateChange(state: IntArray): Boolean {
        val now = state.contains(android.R.attr.state_pressed)
        if (now == pressed) return false
        pressed = now
        invalidateSelf()
        return true
    }

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
