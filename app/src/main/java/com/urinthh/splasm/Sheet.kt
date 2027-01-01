package com.urinthh.splasm

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Every choice in the app opens in this: the black and red frame of the Game Panel, over the moving
 * background. It is part of the app's own screen, so no system popup or navigation bar appears.
 */
class Sheet(private val activity: Activity) {

    /** One thing that can be chosen. [dot] is a color to show instead of an icon. */
    class Item(
        val title: String,
        val detail: String? = null,
        val icon: Drawable? = null,
        val dot: Int? = null,
        val chosen: Boolean = false
    )

    private val density = activity.resources.displayMetrics.density
    private var root: FrameLayout? = null
    private var behind: View? = null
    private var overlay: View? = null

    val shown: Boolean get() = overlay != null

    /** [behind] fades away while a sheet is open, so only the background is left around it. */
    fun attach(root: FrameLayout, behind: View) {
        this.root = root
        this.behind = behind
    }

    /** A grid of choices. Picking one closes the sheet. */
    fun pick(
        title: String,
        items: List<Item>,
        note: String? = null,
        warning: String? = null,
        picked: (Int) -> Unit
    ) {
        val views = items.mapIndexed { index, item ->
            row(item, if (item.chosen) "✓" else null).first.apply {
                setOnClickListener {
                    dismiss()
                    picked(index)
                }
            }
        }
        show(title, grid(views), note, warning, emptyList())
    }

    /** Choices that can be ticked, and a button that takes the ticked ones. */
    fun tick(title: String, items: List<Item>, action: String, done: (List<Int>) -> Unit) {
        val ticked = BooleanArray(items.size)
        val views = items.mapIndexed { index, item ->
            val (view, mark) = row(item, "◇")
            view.setOnClickListener {
                ticked[index] = !ticked[index]
                mark.text = if (ticked[index]) "◆" else "◇"
                (view.background as CutCorner).active = ticked[index]
            }
            view
        }
        show(title, grid(views), null, null, listOf("CANCEL" to {}, action to { done(items.indices.filter { ticked[it] }) }))
    }

    /** A message with buttons. */
    fun tell(title: String, message: String, actions: List<Pair<String, () -> Unit>>) {
        val words = text(message, 12f, 0xFFD8D8DE.toInt()).apply {
            setLineSpacing(0f, 1.12f)
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        show(title, words, null, null, actions + ("CLOSE" to {}))
    }

    fun dismiss() {
        val view = overlay ?: return
        overlay = null
        view.isClickable = false
        view.animate().alpha(0f).setDuration(140).withEndAction { root?.removeView(view) }.start()
        behind?.animate()?.alpha(1f)?.setDuration(180)?.start()
    }

    private fun show(title: String, content: View, note: String?, warning: String?, actions: List<Pair<String, () -> Unit>>) {
        val root = root ?: return
        overlay?.let { root.removeView(it) }

        val cover = FrameLayout(activity).apply {
            setBackgroundColor(0x40000000)
            isClickable = true
            setOnClickListener { dismiss() }
        }
        val frame = PanelBody(activity) { dismiss() }
        // dark enough to read on, thin enough to see the background move
        frame.addView(View(activity).apply { setBackgroundColor(0xCC08080A.toInt()) }, FrameLayout.LayoutParams(-1, -1))

        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        val header = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(text("◆", 11f, 0xFFFF2A2A.toInt()).apply { setPadding(dp(2), 0, dp(8), 0) })
        header.addView(text(title, 14f, Color.WHITE).apply {
            typeface = activity.resources.getFont(R.font.orbitron_bold)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(text("✕", 15f, 0xFFFF5A5A.toInt()).apply {
            setPadding(dp(14), dp(4), dp(6), dp(4))
            contentDescription = "Close"
            setOnClickListener { dismiss() }
        })
        column.addView(header)
        if (note != null) column.addView(text(note, 11f, 0xFFB9B9C0.toInt()).apply { setPadding(dp(2), dp(2), 0, 0) })
        if (warning != null) column.addView(text(warning, 11f, 0xFFFFB020.toInt()).apply { setPadding(dp(2), dp(1), 0, 0) })
        column.addView(View(activity).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xFFFF2A2A.toInt(), 0x55FF2A2A, 0x00FF2A2A)
            )
        }, LinearLayout.LayoutParams(-1, dp(1)).apply {
            topMargin = dp(6)
            bottomMargin = dp(6)
        })

        val scroll = ScrollView(activity).apply {
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(16))
            addView(content)
        }
        column.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        if (actions.isNotEmpty()) {
            val buttons = LinearLayout(activity).apply { gravity = Gravity.END }
            actions.forEachIndexed { index, (label, action) ->
                // the last one that does something is the one lit up
                val main = label != "CLOSE" && actions.drop(index + 1).all { it.first == "CLOSE" }
                buttons.addView(button(label, main) {
                    dismiss()
                    action()
                }, LinearLayout.LayoutParams(-2, dp(32)).apply { leftMargin = dp(8) })
            }
            column.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        frame.addView(column, FrameLayout.LayoutParams(-1, -2))

        val wide = if (root.width > 0) root.width else activity.resources.displayMetrics.widthPixels
        cover.addView(frame, FrameLayout.LayoutParams(minOf(dp(620), wide - dp(32)), -2, Gravity.CENTER).apply {
            topMargin = dp(8)
            bottomMargin = dp(8)
        })
        root.addView(cover, FrameLayout.LayoutParams(-1, -1))
        overlay = cover

        cover.alpha = 0f
        cover.animate().alpha(1f).setDuration(180).start()
        frame.scaleX = 0.94f
        frame.scaleY = 0.94f
        frame.animate().scaleX(1f).scaleY(1f).setDuration(200).setInterpolator(DecelerateInterpolator()).start()
        behind?.animate()?.alpha(0f)?.setDuration(180)?.start()
    }

    /** Two to a line, to use the width of a phone held sideways. */
    private fun grid(views: List<View>): View {
        val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        for (pair in views.chunked(2)) {
            val line = LinearLayout(activity)
            for (view in pair) {
                line.addView(view, LinearLayout.LayoutParams(0, -1, 1f).apply {
                    leftMargin = dp(2)
                    rightMargin = dp(2)
                })
            }
            if (pair.size == 1) line.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
            column.addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
        }
        return column
    }

    /** The row and the mark at its end. */
    private fun row(item: Item, mark: String?): Pair<View, TextView> {
        val view = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = CutCorner(density).apply { active = item.chosen }
            setPadding(dp(12), dp(8), dp(12), dp(8))
            minimumHeight = dp(46)
            isClickable = true
            isFocusable = true
        }
        if (item.icon != null) {
            view.addView(ImageView(activity).apply { setImageDrawable(item.icon) },
                LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(10) })
        }
        if (item.dot != null) {
            view.addView(View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(item.dot)
                }
            }, LinearLayout.LayoutParams(dp(14), dp(14)).apply { rightMargin = dp(10) })
        }
        val words = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        words.addView(text(item.title, 13f, Color.WHITE).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (item.detail != null) {
            words.addView(text(item.detail, 10.5f, 0xFFA9A9B1.toInt(), bold = false).apply { setPadding(0, dp(1), 0, 0) })
        }
        view.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        val end = text(mark.orEmpty(), 14f, 0xFFFF5A5A.toInt()).apply { setPadding(dp(8), 0, 0, 0) }
        view.addView(end)
        return view to end
    }

    private fun button(label: String, main: Boolean, action: () -> Unit) = text(label, 10.5f, Color.WHITE).apply {
        typeface = activity.resources.getFont(R.font.orbitron_bold)
        gravity = Gravity.CENTER
        background = CutCorner(density).apply { active = main }
        setPadding(dp(18), 0, dp(18), 0)
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = true) = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(color)
        typeface = Typeface.create("sans-serif-condensed", if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun dp(value: Int) = (value * density).toInt()
}
