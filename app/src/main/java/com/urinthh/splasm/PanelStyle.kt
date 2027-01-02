package com.urinthh.splasm

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.TextView

/* The small pieces every page of the Game Panel is made of. */

internal fun Context.panelDp(value: Int) = (value * resources.displayMetrics.density).toInt()

internal fun Context.panelText(value: String, size: Float, color: Int) = TextView(this).apply {
    text = value
    textSize = size
    setTextColor(color)
    typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    includeFontPadding = false
}

internal fun Context.panelBox(color: Int, edge: Int, radius: Int) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = panelDp(radius).toFloat()
    setStroke(panelDp(1), edge)
}

/** Paints a button red while it is on. */
internal fun Context.lightUp(chip: TextView, on: Boolean) {
    chip.background =
        if (on) panelBox(0xFF8E0E14.toInt(), 0xFFFF6A6A.toInt(), 5) else panelBox(0xFF1C070A.toInt(), 0x99FF2A2A.toInt(), 5)
}
