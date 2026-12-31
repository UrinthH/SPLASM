package com.urinthh.splasm

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** The sheet of tweak switches that opens from the right. */
class TweaksPanel(context: Context, private val boost: Boost) : FrameLayout(context) {

    private val note = label("", 11f, 0xFFFF9A9A.toInt())
    private val sheet = ScrollView(context)

    init {
        visibility = View.GONE
        setBackgroundColor(0x99000000.toInt())
        setOnClickListener { close() }

        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(18), dp(14))
        }
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(label("TWEAKS", 17f, 0xFFFFFFFF.toInt(), bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        val done = label("CLOSE", 12f, 0xFFFF4A4A.toInt(), bold = true).apply {
            setPadding(dp(12), dp(10), 0, dp(10))
            setOnClickListener { close() }
        }
        header.addView(done)
        list.addView(header)
        list.addView(note)
        Tweak.values().forEach { list.addView(row(it)) }
        list.addView(
            label("They turn on with Optimize & Launch and turn off when you return to SPLASM.", 10.5f, 0xFF8A8A92.toInt())
                .apply { setPadding(0, dp(10), 0, 0) }
        )

        sheet.addView(list)
        sheet.setBackgroundColor(0xF50C0C0F.toInt())
        sheet.isClickable = true
        addView(sheet, LayoutParams(dp(340), -1, Gravity.END))
    }

    val isOpen: Boolean get() = visibility == View.VISIBLE

    fun open() {
        visibility = View.VISIBLE
        sheet.translationX = dp(340).toFloat()
        sheet.animate().translationX(0f).setDuration(220).start()
    }

    fun close() {
        visibility = View.GONE
    }

    fun setNote(value: String) {
        note.text = value
    }

    fun setCutout(right: Int) = sheet.setPadding(0, 0, right, 0)

    private fun row(tweak: Tweak): View {
        val reason = boost.unavailable(tweak)
        val words = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        words.addView(label(tweak.title, 13.5f, 0xFFFFFFFF.toInt(), bold = true))
        words.addView(label(reason ?: tweak.detail, 10.5f, 0xFFA0A0A8.toInt()))

        @Suppress("UseSwitchCompatOrMaterialCode")
        val toggle = Switch(context).apply {
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(0xFFFF2A2A.toInt(), 0xFFB0B0B8.toInt()))
            trackTintList = ColorStateList(states, intArrayOf(0x88FF2A2A.toInt(), 0x55FFFFFF))
            isChecked = boost.isOn(tweak)
            isEnabled = reason == null
            contentDescription = tweak.title
            setOnCheckedChangeListener { _, on -> boost.set(tweak, on) }
        }
        return LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9), 0, dp(9))
            addView(words, LinearLayout.LayoutParams(0, -2, 1f))
            addView(toggle)
        }
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        typeface = Typeface.create("sans-serif-condensed", if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
