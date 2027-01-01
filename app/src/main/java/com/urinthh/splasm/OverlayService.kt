package com.urinthh.splasm

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/** Keeps SPLASM running, boosts the volume, and draws the crosshair, monitor and auto tapper over other apps. */
class OverlayService : Service() {

    companion object {
        const val CROSSHAIR = "crosshair"
        const val MONITOR = "monitor"
        const val CLICKER = "clicker"
        const val VOLUME = "volume"

        /** Draws nothing: only keeps SPLASM running. */
        const val GUARD = "guard"

        /** Every overlay and the booster. Keep running is left as it is. */
        const val ALL = "all"
        private const val OFF = "off"
        private const val QUIT = "quit"

        var crosshair = false
            private set
        var monitor = false
            private set
        var clicker = false
            private set

        /** True while the volume slider is up. */
        var boosting = false
            private set
        var volume = 0
            private set
        var onChange: (() -> Unit)? = null

        @SuppressLint("StaticFieldLeak")
        private var instance: OverlayService? = null

        /** [value] is the crosshair color. */
        fun start(context: Context, kind: String, value: Int = 0) {
            context.startForegroundService(
                Intent(context, OverlayService::class.java).setAction(kind).putExtra("value", value)
            )
        }

        fun stop(context: Context, kind: String) {
            if (instance == null) return
            context.startService(Intent(context, OverlayService::class.java).setAction(OFF).putExtra("kind", kind))
        }

        /** Stops the tapping while you are inside SPLASM. */
        fun pauseClicker() {
            instance?.setTapping(false)
        }
    }

    private lateinit var windows: WindowManager
    private val main = Handler(Looper.getMainLooper())

    private var crosshairView: View? = null
    private var monitorView: HudView? = null
    private var reading: Thread? = null
    private var guard = false
    private val boost = BoostControl { main.post { showBoostState() } }
    private var volumeView: VolumePanel? = null
    private val poll = object : Runnable {
        override fun run() {
            if (volumeView == null) return
            boost.refresh()
            showBoostState()
            main.postDelayed(this, 3000)
        }
    }
    private var marker: View? = null
    private var bar: LinearLayout? = null
    private var markerParams: WindowManager.LayoutParams? = null
    private var startButton: TextView? = null

    @Volatile
    private var tapping = false
    private var loop: Thread? = null
    private var swipe = false
    private val waits = longArrayOf(500, 1000, 2000, 5000)
    private var wait = 1

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = setTapping(false)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windows = getSystemService(WindowManager::class.java)
        instance = this
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification())
        }
        try {
            when (intent?.action) {
                CROSSHAIR -> showCrosshair(intent.getIntExtra("value", 0xFFFF2A2A.toInt()))
                MONITOR -> showMonitor()
                CLICKER -> showClicker()
                VOLUME -> showVolume()
                GUARD -> {
                    guard = true
                }
                OFF -> {
                    val kind = intent.getStringExtra("kind") ?: ALL
                    if (kind == VOLUME || kind == ALL) normalSound()
                    hide(kind)
                }
                QUIT -> {
                    KeepAlive.set(this, false)
                    normalSound()
                    hide(ALL)
                    hide(GUARD)
                }
                // Android restarted the service after closing it
                else -> {
                    guard = KeepAlive.enabled(this)
                    // a booster inside Shizuku is still running by itself
                    if (savedBoost().getBoolean("on", false) && !savedBoost().getBoolean("stays", false)) showVolume()
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Allow SPLASM to display over other apps", Toast.LENGTH_LONG).show()
        }
        update()
        return if (guard) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        hide(ALL)
        unregisterReceiver(screenOff)
        instance = null
        update()
        super.onDestroy()
    }

    private fun update() {
        crosshair = crosshairView != null
        monitor = monitorView != null
        clicker = marker != null
        boosting = volumeView != null
        volume = boost.level
        onChange?.invoke()
        if (!crosshair && !monitor && !clicker && !boosting && !guard) stopSelf()
    }

    private fun hide(kind: String) {
        if (kind == CROSSHAIR || kind == ALL) {
            crosshairView?.let { windows.removeView(it) }
            crosshairView = null
        }
        if (kind == GUARD) guard = false
        if (kind == VOLUME || kind == ALL) {
            main.removeCallbacks(poll)
            boost.detach()
            volumeView?.let { windows.removeView(it) }
            volumeView = null
        }
        if (kind == MONITOR || kind == ALL) {
            reading?.interrupt()
            reading = null
            monitorView?.let { windows.removeView(it) }
            monitorView = null
        }
        if (kind == CLICKER || kind == ALL) {
            setTapping(false)
            marker?.let { windows.removeView(it) }
            bar?.let { windows.removeView(it) }
            marker = null
            bar = null
        }
    }

    /** A bubble over the game that opens into the boost slider. */
    private fun showVolume() {
        hide(VOLUME)
        val saved = savedBoost()
        val running = boost.adopt()
        val level = if (running) boost.level else saved.getInt("level", 10)
        val place = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, true)
        place.gravity = Gravity.TOP or Gravity.START
        place.x = dp(8)
        place.y = resources.displayMetrics.heightPixels * 2 / 5
        val view = VolumePanel(this, level, object : VolumePanel.Actions {
            override fun level(decibels: Int) {
                boost.setLevel(decibels)
                volume = boost.level
            }

            override fun levelChosen(decibels: Int) {
                savedBoost().edit().putInt("level", decibels).apply()
                update()
            }

            override fun nextMethod() {
                val next = boost.method % VolumeBoost.METHODS + 1
                savedBoost().edit().putInt("method", next).apply()
                startBoost(next, boost.level, saved.getBoolean("keep", true))
            }

            override fun toggleStays() {
                val keep = !boost.stays
                savedBoost().edit().putBoolean("keep", keep).apply()
                startBoost(boost.method, boost.level, keep)
            }

            override fun report() = copySoundReport()

            override fun off() = stop(this@OverlayService, VOLUME)

            override fun move(dx: Int, dy: Int) {
                val panel = volumeView ?: return
                place.x += dx
                place.y += dy
                windows.updateViewLayout(panel, place)
            }
        })
        windows.addView(view, place)
        volumeView = view
        saved.edit().putBoolean("on", true).apply()
        if (running) {
            saved.edit().putBoolean("stays", true).apply()
            showBoostState()
        } else {
            startBoost(saved.getInt("method", 1), level, saved.getBoolean("keep", true))
        }
        main.postDelayed(poll, 3000)
    }

    private fun startBoost(method: Int, level: Int, keep: Boolean) {
        boost.start(method, level, keep)
        savedBoost().edit().putBoolean("stays", boost.stays).apply()
        showBoostState()
    }

    private fun normalSound() {
        boost.stop()
        savedBoost().edit().putBoolean("on", false).apply()
    }

    private fun showBoostState() {
        volumeView?.show(boost.method, boost.stays, boost.note)
    }

    /** What the phone's audio system says while the sound plays, to find out why a boost is not heard. */
    private fun copySoundReport() {
        if (!Shell.connected) {
            Toast.makeText(this, "Start Shizuku first, then tap REPORT", Toast.LENGTH_LONG).show()
            return
        }
        val about = boost.describe()
        thread {
            val dump = Shell.exec("dumpsys media.audio_flinger").output
            val text = (listOf("SPLASM sound | ${Build.MODEL} | Android ${Build.VERSION.RELEASE}", about) +
                soundLines(dump)).joinToString("\n")
            main.post {
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("SPLASM sound report", text))
                Toast.makeText(this, "Sound report copied. Paste it in your chat.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun savedBoost() = getSharedPreferences("volume", Context.MODE_PRIVATE)

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun params(width: Int, height: Int, touchable: Boolean) = WindowManager.LayoutParams(
        width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT
    ).apply {
        // Android 12+ only lets touches through a window that is a little see-through
        if (!touchable) alpha = 0.8f
        if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun showCrosshair(color: Int) {
        hide(CROSSHAIR)
        val view = Cross(this, color, ring = false)
        windows.addView(view, params(dp(40), dp(40), touchable = false).apply { gravity = Gravity.CENTER })
        crosshairView = view
    }

    /** Top left, and touches go straight through it to the game. */
    private fun showMonitor() {
        hide(MONITOR)
        val view = HudView(this)
        windows.addView(view, params(-2, -2, touchable = false).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(6)
            y = dp(4)
        })
        monitorView = view
        reading = thread {
            val reader = HudReader(applicationContext)
            try {
                while (!Thread.currentThread().isInterrupted) {
                    runCatching { reader.read() }.getOrNull()?.let { data -> main.post { view.show(data) } }
                    Thread.sleep(1000)
                }
            } catch (e: InterruptedException) {
                // the monitor was switched off
            } finally {
                reader.close()
            }
        }
    }

    private fun showClicker() {
        hide(CLICKER)
        val target = Cross(this, 0xFFFFD21F.toInt(), ring = true)
        val place = params(dp(48), dp(48), touchable = true).apply { gravity = Gravity.CENTER }
        windows.addView(target, place)
        marker = target
        markerParams = place
        drag(target, place)

        val controls = LinearLayout(this).apply { setBackgroundColor(0xE6101013.toInt()) }
        fun button(label: String, action: (TextView) -> Unit) = TextView(this).apply {
            text = label
            textSize = 12f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setOnClickListener { action(this) }
            controls.addView(this)
        }
        startButton = button("▶ START") { setTapping(!tapping) }
        button(if (swipe) "SWIPE" else "TAP") {
            setTapping(false)
            swipe = !swipe
            it.text = if (swipe) "SWIPE" else "TAP"
        }
        button("${waits[wait] / 1000.0} s") {
            setTapping(false)
            wait = (wait + 1) % waits.size
            it.text = "${waits[wait] / 1000.0} s"
        }
        button("✕") {
            hide(CLICKER)
            update()
        }
        windows.addView(controls, params(-2, -2, touchable = true).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(8)
        })
        bar = controls
    }

    private fun setTapping(on: Boolean) {
        val target = marker ?: return
        val place = markerParams ?: return
        if (on && !Shell.connected) {
            Toast.makeText(this, "Shizuku is not connected", Toast.LENGTH_SHORT).show()
            return
        }
        if (on == tapping) return
        tapping = on
        loop?.interrupt()
        loop = null
        // while running, the taps must pass through the marker
        place.flags = if (on) place.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        else place.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        place.alpha = if (on) 0.6f else 1f
        windows.updateViewLayout(target, place)
        startButton?.text = if (on) "■ STOP" else "▶ START"
        if (!on) return

        val spot = IntArray(2)
        target.getLocationOnScreen(spot)
        val x = spot[0] + target.width / 2
        val y = spot[1] + target.height / 2
        val command = if (swipe) "input swipe $x $y $x ${y - dp(140)} 200" else "input tap $x $y"
        val pause = waits[wait]
        loop = thread {
            try {
                Thread.sleep(600)
                while (tapping && !Thread.currentThread().isInterrupted) {
                    if (Shell.exec(command).code != 0) break
                    Thread.sleep(pause)
                }
                // a failed tap ends the run, so show START again
                if (!Thread.currentThread().isInterrupted) main.post { setTapping(false) }
            } catch (e: InterruptedException) {
                // stopped
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun drag(view: View, place: WindowManager.LayoutParams) {
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = place.x
                    startY = place.y
                    touchX = event.rawX
                    touchY = event.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    place.x = startX + (event.rawX - touchX).toInt()
                    place.y = startY + (event.rawY - touchY).toInt()
                    windows.updateViewLayout(view, place)
                }
            }
            true
        }
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("overlays", "Overlays", NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, OverlayService::class.java).setAction(QUIT), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, "overlays")
            .setSmallIcon(R.drawable.ic_notification)
            .setLargeIcon(BitmapFactory.decodeResource(resources, R.drawable.notification_large))
            .setContentTitle("SPLASM is running")
            .setContentText("Staying on while you play. Tap Stop to close.")
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    /** A crosshair, with a ring when it marks the spot to tap. */
    private class Cross(context: Context, tint: Int, private val ring: Boolean) : View(context) {
        private val dp = resources.displayMetrics.density
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.STROKE
            strokeWidth = 2 * resources.displayMetrics.density
        }

        override fun onDraw(canvas: Canvas) {
            val x = width / 2f
            val y = height / 2f
            val gap = 4 * dp
            val arm = 14 * dp
            canvas.drawLine(x - arm, y, x - gap, y, line)
            canvas.drawLine(x + gap, y, x + arm, y, line)
            canvas.drawLine(x, y - arm, x, y - gap, line)
            canvas.drawLine(x, y + gap, x, y + arm, line)
            canvas.drawCircle(x, y, 1.2f * dp, line)
            if (ring) canvas.drawCircle(x, y, 18 * dp, line)
        }
    }
}
