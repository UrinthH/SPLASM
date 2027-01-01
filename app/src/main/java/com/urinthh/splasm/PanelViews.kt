package com.urinthh.splasm

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import kotlin.math.abs

/* How the swipe bar and the Game Panel look. */

private const val RED = 0xFFFF2A2A.toInt()
private const val WHITE = 0xFFFFFFFF.toInt()

private fun red(alpha: Int) = (alpha shl 24) or 0x00FF2A2A

/** The thin glowing bar on the left edge. Swipe it to the right to pull the panel out. */
@SuppressLint("ViewConstructor")
class EdgeHandle(
    context: Context,
    private val onDrag: (Float) -> Unit,
    private val onRelease: (Float, Float) -> Unit
) : View(context) {

    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var downX = 0f
    private var speed: VelocityTracker? = null

    override fun onDraw(canvas: Canvas) {
        val top = 10 * dp
        val bottom = height - 10 * dp
        for ((wide, alpha) in listOf(13f to 0x18, 9f to 0x30, 7f to 0x55)) {
            paint.color = red(alpha)
            canvas.drawRoundRect(-wide * dp, top - (wide - 5) * dp, wide * dp, bottom + (wide - 5) * dp, wide * dp, wide * dp, paint)
        }
        paint.color = 0xFF000000.toInt()
        canvas.drawRoundRect(-5 * dp, top, 5.5f * dp, bottom, 4 * dp, 4 * dp, paint)
        paint.color = RED
        canvas.drawRoundRect(-3 * dp, top + 3 * dp, 3.5f * dp, bottom - 3 * dp, 3 * dp, 3 * dp, paint)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        // keep Android's "back" swipe off the bar
        if (Build.VERSION.SDK_INT >= 29) systemGestureExclusionRects = listOf(Rect(0, 0, width, height))
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                speed = VelocityTracker.obtain().also { it.addMovement(event) }
            }
            MotionEvent.ACTION_MOVE -> {
                speed?.addMovement(event)
                onDrag(event.rawX - downX)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val tracker = speed ?: return true
                tracker.addMovement(event)
                tracker.computeCurrentVelocity(1000)
                onRelease(event.rawX - downX, tracker.xVelocity)
                tracker.recycle()
                speed = null
            }
        }
        return true
    }
}

/** The panel itself: a cut-cornered frame with a glowing black and red edge around whatever is inside. */
@SuppressLint("ViewConstructor")
class PanelBody(context: Context, private val onSwipeAway: () -> Unit) : FrameLayout(context) {

    private val dp = resources.displayMetrics.density
    private val shape = Path()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.MITER
    }
    private var sweep: LinearGradient? = null
    private val move = Matrix()
    private var phase = 0f
    private var downX = 0f
    private var downY = 0f

    // the red light travels slowly round the edge
    private val glow = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 4200
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        setWillNotDraw(false)
        isClickable = true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        glow.start()
    }

    override fun onDetachedFromWindow() {
        glow.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val i = 7 * dp
        val cut = 22 * dp
        val small = 8 * dp
        shape.reset()
        shape.moveTo(i + small, i)
        shape.lineTo(w - i - cut, i)
        shape.lineTo(w - i, i + cut)
        shape.lineTo(w - i, h - i - cut)
        shape.lineTo(w - i - cut, h - i)
        shape.lineTo(i + small, h - i)
        shape.lineTo(i, h - i - small)
        shape.lineTo(i, i + small)
        shape.close()
        sweep = LinearGradient(
            0f, 0f, w * 0.7f, h * 0.7f,
            intArrayOf(RED, 0xFF3A0508.toInt(), 0xFF000000.toInt(), 0xFF3A0508.toInt(), RED),
            null, Shader.TileMode.REPEAT
        )
    }

    override fun dispatchDraw(canvas: Canvas) {
        canvas.save()
        canvas.clipPath(shape)
        super.dispatchDraw(canvas)
        canvas.restore()

        line.shader = null
        for ((wide, alpha) in listOf(13f to 0x12, 9f to 0x22, 6f to 0x40)) {
            line.strokeWidth = wide * dp
            line.color = red(alpha)
            canvas.drawPath(shape, line)
        }
        line.strokeWidth = 4 * dp
        line.color = 0xFF000000.toInt()
        canvas.drawPath(shape, line)
        move.setTranslate(width * 1.4f * phase, height * 1.4f * phase)
        sweep?.setLocalMatrix(move)
        line.shader = sweep
        line.color = WHITE
        line.strokeWidth = 1.8f * dp
        canvas.drawPath(shape, line)
        line.shader = null

        // bright marks on the cut corners
        line.color = RED
        line.strokeWidth = 3 * dp
        val i = 7 * dp
        val cut = 22 * dp
        canvas.drawLine(width - i - cut, i, width - i, i + cut, line)
        canvas.drawLine(width - i, height - i - cut, width - i - cut, height - i, line)
    }

    /** A swipe to the left closes the panel. The volume slider keeps its own swipes. */
    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val slop = ViewConfiguration.get(context).scaledTouchSlop * 3
                if (dx < -slop && abs(dx) > abs(event.y - downY) * 2) return true
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = event.x
            downY = event.y
        }
        if (event.actionMasked == MotionEvent.ACTION_UP && event.x - downX < -40 * dp) onSwipeAway()
        return true
    }
}

/** Battery, Balance and Performance side by side. */
@SuppressLint("ViewConstructor")
class ProfileBar(context: Context, private val onPick: (Profile) -> Unit) : View(context) {

    private val dp = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = resources.getFont(R.font.orbitron_bold)
        textSize = 8.5f * resources.displayMetrics.density
        letterSpacing = 0.04f
    }
    private val path = Path()
    private val icons: List<Drawable> = listOf(R.drawable.ic_panel_battery, R.drawable.ic_panel_balance, R.drawable.ic_panel_performance)
        .map { context.getDrawable(it)!!.mutate() }

    // where each one starts and ends, as parts of the width; the longest word gets the most room
    private val edges = floatArrayOf(0f, 0.3f, 0.61f, 1f)

    var chosen = Profile.BALANCE
        set(value) {
            field = value
            invalidate()
        }

    private fun slant(l: Float, t: Float, r: Float, b: Float, lean: Float) {
        path.reset()
        path.moveTo(l + lean, t)
        path.lineTo(r, t)
        path.lineTo(r - lean, b)
        path.lineTo(l, b)
        path.close()
    }

    override fun onDraw(canvas: Canvas) {
        val top = 5 * dp
        val bottom = height - 5 * dp
        val lean = 9 * dp
        for (profile in Profile.values()) {
            val i = profile.ordinal
            val l = edges[i] * width + 2 * dp
            val r = edges[i + 1] * width - 2 * dp
            slant(l, top, r, bottom, lean)
            val on = profile == chosen
            if (on) {
                line.color = red(0x28)
                line.strokeWidth = 8 * dp
                canvas.drawPath(path, line)
                line.color = red(0x50)
                line.strokeWidth = 4 * dp
                canvas.drawPath(path, line)
                fill.shader = LinearGradient(0f, top, 0f, bottom, 0xFFD0141C.toInt(), 0xFF4A0306.toInt(), Shader.TileMode.CLAMP)
            } else {
                fill.shader = null
                fill.color = 0xC00B0B0E.toInt()
            }
            canvas.drawPath(path, fill)
            line.color = if (on) 0xFFFF6A6A.toInt() else red(0x55)
            line.strokeWidth = 1.2f * dp
            canvas.drawPath(path, line)

            val icon = icons[i]
            val size = (13 * dp).toInt()
            val gap = 4 * dp
            val wide = size + gap + text.measureText(profile.title)
            val start = (l + r - wide) / 2
            val middle = height / 2f
            icon.setBounds(start.toInt(), (middle - size / 2f).toInt(), start.toInt() + size, (middle + size / 2f).toInt())
            icon.setTint(if (on) WHITE else 0xFFA6A6AE.toInt())
            icon.draw(canvas)
            text.color = if (on) WHITE else 0xFFA6A6AE.toInt()
            canvas.drawText(profile.title, start + size + gap, middle + text.textSize * 0.36f, text)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val index = (1..2).count { event.x >= edges[it] * width }
            performClick()
            onPick(Profile.values()[index])
        }
        return true
    }
}

/** A round tool with its name under it. It lights up red while switched on. */
@SuppressLint("ViewConstructor")
class ToolTile(context: Context, icon: Int, name: String, onTap: () -> Unit) : View(context) {

    private val dp = resources.displayMetrics.density
    private val art = context.getDrawable(icon)!!.mutate()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
        textSize = 10 * resources.displayMetrics.density
    }

    var label = name
        set(value) {
            field = value
            contentDescription = value
            invalidate()
        }

    var active = false
        set(value) {
            field = value
            invalidate()
        }

    init {
        contentDescription = name
        isClickable = true
        isFocusable = true
        setOnClickListener { onTap() }
    }

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f
        val r = 18 * dp
        val y = r + 5 * dp
        if (active) {
            fill.color = red(0x22)
            canvas.drawCircle(x, y, r + 5 * dp, fill)
            fill.color = red(0x44)
            canvas.drawCircle(x, y, r + 2.5f * dp, fill)
            fill.shader = LinearGradient(0f, y - r, 0f, y + r, 0xFFE0161F.toInt(), 0xFF5C0408.toInt(), Shader.TileMode.CLAMP)
        } else {
            fill.shader = null
            fill.color = 0xD0121216.toInt()
        }
        canvas.drawCircle(x, y, r, fill)
        fill.shader = null
        line.strokeWidth = 1.2f * dp
        line.color = if (active) 0xFFFF7070.toInt() else red(0x66)
        canvas.drawCircle(x, y, r, line)

        val half = 10 * dp
        art.setBounds((x - half).toInt(), (y - half).toInt(), (x + half).toInt(), (y + half).toInt())
        art.draw(canvas)

        text.color = if (active) WHITE else 0xFFD2D2D8.toInt()
        canvas.drawText(label, x, y + r + 12.5f * dp, text)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        val s = if (isPressed) 0.9f else 1f
        animate().scaleX(s).scaleY(s).setDuration(80).start()
    }
}

/** The small diamond on the panel's edge that closes it. */
class CloseTab(context: Context) : View(context) {

    private val dp = resources.displayMetrics.density
    private val path = Path()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val r = 11 * dp
        path.reset()
        path.moveTo(x, y - r)
        path.lineTo(x + r, y)
        path.lineTo(x, y + r)
        path.lineTo(x - r, y)
        path.close()
        line.color = red(0x44)
        line.strokeWidth = 5 * dp
        canvas.drawPath(path, line)
        fill.color = 0xFF12030A.toInt()
        canvas.drawPath(path, fill)
        line.color = RED
        line.strokeWidth = 1.5f * dp
        canvas.drawPath(path, line)
        line.color = WHITE
        line.strokeWidth = 1.8f * dp
        canvas.drawLine(x + 2 * dp, y - 4 * dp, x - 2.5f * dp, y, line)
        canvas.drawLine(x - 2.5f * dp, y, x + 2 * dp, y + 4 * dp, line)
    }
}
