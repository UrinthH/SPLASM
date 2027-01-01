package com.urinthh.splasm

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** The choices for one game under Shader Optimization. */
class GameSheet(
    private val activity: Activity,
    private val game: String,
    /** "angle", "native", or null when the phone decides. */
    private val driver: String?,
    private val angleFound: Boolean,
    private val picked: (Choice) -> Unit
) {
    enum class Choice(val title: String, val detail: String, val driver: String?) {
        PRECOMPILE("Precompile game", "Compiles the game's app code ahead of time. Can shorten some loading hitches.", null),
        ANGLE("Use ANGLE driver", "Runs OpenGL ES on top of Vulkan. Helps some phones, hurts others.", "angle"),
        NATIVE("Use native GPU driver", "Forces the phone maker's own graphics driver.", "native"),
        DEFAULT("System default driver", "Removes this game's driver choice.", null)
    }

    private val density = activity.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).toInt()

    private val dialog = Dialog(activity).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
    }

    fun show() {
        dialog.setContentView(view())
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        val width = minOf(dp(560), activity.resources.displayMetrics.widthPixels - dp(24))
        dialog.window?.setLayout(width, -2)
    }

    fun view(): View {
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = box(0xFF101013.toInt(), 0xFFFF2A2A.toInt(), 14)
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }
        column.addView(text(game, 16f, Color.WHITE).apply {
            typeface = activity.resources.getFont(R.font.orbitron_bold)
            maxLines = 1
        })
        val current = when (driver) {
            "angle" -> "ANGLE"
            "native" -> "Native"
            else -> "System default"
        }
        column.addView(text("Restart the game after a change. Current GPU driver: $current", 11f, 0xFFB9B9C0.toInt()).apply {
            setPadding(0, dp(4), 0, dp(2))
        })
        if (!angleFound) {
            column.addView(text("ANGLE does not seem to be on this phone, so choosing it may do nothing.", 11f, 0xFFFFB020.toInt()))
        }
        val choices = Choice.values()
        for (pair in choices.toList().chunked(2)) {
            val row = LinearLayout(activity)
            for (choice in pair) {
                row.addView(option(choice), LinearLayout.LayoutParams(0, -1, 1f).apply {
                    leftMargin = dp(3)
                    rightMargin = dp(3)
                })
            }
            column.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        column.addView(text("CLOSE", 12f, 0xFFFF5A5A.toInt()).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(8))
            setOnClickListener { dialog.dismiss() }
        })
        return ScrollView(activity).apply { addView(column) }
    }

    private fun option(choice: Choice): View {
        // precompiling is a job to run, not a driver, so it is never ticked
        val on = choice != Choice.PRECOMPILE && choice.driver == driver
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = box(
                if (on) 0xFF3A0A0E.toInt() else 0xFF1B1B20.toInt(), if (on) 0xFFFF5A5A.toInt() else 0x44FF2A2A, 10
            )
            addView(text(if (on) "${choice.title}  ✓" else choice.title, 13f, Color.WHITE).apply {
                typeface = Typeface.DEFAULT_BOLD
            })
            addView(text(choice.detail, 10.5f, 0xFFB9B9C0.toInt()).apply { setPadding(0, dp(3), 0, 0) })
            isFocusable = true
            setOnClickListener {
                dialog.dismiss()
                picked(choice)
            }
        }
    }

    private fun text(value: String, size: Float, color: Int) = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(color)
    }

    private fun box(color: Int, edge: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), edge)
    }
}
