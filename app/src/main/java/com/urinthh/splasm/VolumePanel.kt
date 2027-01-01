package com.urinthh.splasm

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.abs

/** The floating volume control: a small bubble over your game that opens into a slider. */
@SuppressLint("ViewConstructor")
class VolumePanel(context: Context, level: Int, private val actions: Actions) : LinearLayout(context) {

    interface Actions {
        fun level(decibels: Int)
        fun levelChosen(decibels: Int)
        fun nextMethod()
        fun toggleStays()
        fun report()
        fun off()
        fun move(dx: Int, dy: Int)
    }

    private val bubble = text("", 13f)
    private val value = text("", 15f)
    private val note = text("", 11f)
    private val method = button("METHOD 1") { actions.nextMethod() }
    private val stays = button("STAYS ON") { actions.toggleStays() }
    private val panel = LinearLayout(context)

    init {
        orientation = VERTICAL
        bubble.background = box(0xE6101013.toInt(), 22)
        bubble.setPadding(dp(12), dp(9), dp(12), dp(9))
        addView(bubble, LayoutParams(-2, -2))

        panel.orientation = VERTICAL
        panel.background = box(0xF2101013.toInt(), 10)
        panel.setPadding(dp(12), dp(8), dp(12), dp(8))
        panel.visibility = GONE
        panel.addView(value)
        panel.addView(SeekBar(context).apply {
            max = VolumeBoost.MAX
            progress = level
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    label(progress)
                    actions.level(progress)
                }

                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = actions.levelChosen(bar.progress)
            })
        }, LayoutParams(dp(230), dp(36)))
        panel.addView(note, LayoutParams(dp(230), -2))
        val row = LinearLayout(context)
        row.addView(method)
        row.addView(stays)
        row.addView(button("REPORT") { actions.report() })
        row.addView(button("NORMAL") { actions.off() })
        panel.addView(row)
        addView(panel, LayoutParams(-2, -2).apply { topMargin = dp(4) })

        label(level)
        dragOrTap()
    }

    fun show(number: Int, keeps: Boolean, message: String) {
        method.text = "METHOD $number"
        stays.text = if (keeps) "STAYS ON" else "STAYS OFF"
        val after = if (keeps) "Stays on if SPLASM closes." else "Stops if SPLASM closes."
        note.text = "$message\n$after"
    }

    private fun label(level: Int) {
        bubble.text = "🔊 +$level"
        value.text = "Volume boost +$level dB"
        value.setTextColor(if (level > 20) 0xFFFF5A5A.toInt() else 0xFFFFFFFF.toInt())
    }

    /** Tap the bubble to open or close the slider, drag it to move it out of the way. */
    @SuppressLint("ClickableViewAccessibility")
    private fun dragOrTap() {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var lastX = 0f
        var lastY = 0f
        var moved = false
        bubble.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.rawX
                    lastY = event.rawY
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - lastX
                    val dy = event.rawY - lastY
                    if (moved || abs(dx) > slop || abs(dy) > slop) {
                        moved = true
                        actions.move(dx.toInt(), dy.toInt())
                        lastX = event.rawX
                        lastY = event.rawY
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) {
                    panel.visibility = if (panel.visibility == GONE) VISIBLE else GONE
                }
            }
            true
        }
    }

    private fun text(value: String, size: Float) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(0xFFFFFFFF.toInt())
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun button(label: String, action: () -> Unit) = text(label, 12f).apply {
        setTextColor(0xFFFF5A5A.toInt())
        setPadding(0, dp(8), dp(14), dp(4))
        setOnClickListener { action() }
    }

    private fun box(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), 0xFFB3202A.toInt())
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
