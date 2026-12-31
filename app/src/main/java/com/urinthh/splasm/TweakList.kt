package com.urinthh.splasm

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

data class CardState(val text: String, val active: Boolean)

/** The wide cards on the right, scrolling up and down. Tap a card to use it, RESET to undo it. */
class TweakList(
    context: Context,
    private val onTap: (Tweak) -> Unit,
    private val onReset: (Tweak) -> Unit,
    onResetAll: () -> Unit
) : ScrollView(context) {

    private class Card(val back: CutCorner, val status: TextView, val reset: TextView)

    private val cards = mutableMapOf<Tweak, Card>()

    init {
        isVerticalScrollBarEnabled = false
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(22))

        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(
            label("TWEAKS", 14f, 0xFFFFFFFF.toInt(), bold = true).apply { letterSpacing = 0.14f },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        header.addView(label("RESET ALL", 10.5f, 0xFFFF5A5A.toInt(), bold = true).apply {
            setPadding(dp(12), dp(10), dp(4), dp(10))
            setOnClickListener { onResetAll() }
        })
        column.addView(header)
        Tweak.values().forEach { column.addView(card(it), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) }) }
        addView(column)
    }

    fun update(state: (Tweak) -> CardState) {
        for ((tweak, card) in cards) {
            val now = state(tweak)
            card.back.active = now.active
            card.status.text = "◆ ${now.text}"
            card.status.setTextColor(if (now.active) 0xFF35E07A.toInt() else 0xFF8A8A92.toInt())
            card.reset.visibility = if (now.active) View.VISIBLE else View.INVISIBLE
        }
    }

    private fun card(tweak: Tweak): View {
        val back = CutCorner(resources.displayMetrics.density)
        val view = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = back
            setPadding(dp(14), dp(9), dp(10), dp(4))
            isClickable = true
            isFocusable = true
            contentDescription = "${tweak.title}. ${tweak.detail}"
            setOnClickListener { onTap(tweak) }
        }
        view.addView(label(tweak.title, 13f, 0xFFFFFFFF.toInt(), bold = true))
        view.addView(label(tweak.detail, 10f, 0xFFB4B4BC.toInt()).apply { setPadding(0, dp(2), 0, 0) })

        val bottom = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val status = label("", 10f, 0xFF8A8A92.toInt(), bold = true)
        bottom.addView(status, LinearLayout.LayoutParams(0, -2, 1f))
        val reset = label("RESET", 10.5f, 0xFFFF5A5A.toInt(), bold = true).apply {
            setPadding(dp(14), dp(6), dp(4), dp(6))
            visibility = View.INVISIBLE
            setOnClickListener { onReset(tweak) }
        }
        bottom.addView(reset)
        view.addView(bottom)
        cards[tweak] = Card(back, status, reset)
        return view
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        typeface = Typeface.create("sans-serif-condensed", if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
