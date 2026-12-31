package com.urinthh.splasm

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.StatFs
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** Draws the crosshair, the hardware monitor and the auto tapper over other apps. */
class OverlayService : Service() {

    companion object {
        const val CROSSHAIR = "crosshair"
        const val MONITOR = "monitor"
        const val CLICKER = "clicker"
        const val ALL = "all"
        private const val OFF = "off"

        var crosshair = false
            private set
        var monitor = false
            private set
        var clicker = false
            private set
        var onChange: (() -> Unit)? = null

        @SuppressLint("StaticFieldLeak")
        private var instance: OverlayService? = null

        fun start(context: Context, kind: String, color: Int = 0) {
            context.startForegroundService(
                Intent(context, OverlayService::class.java).setAction(kind).putExtra("color", color)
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
    private var monitorView: TextView? = null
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

    private var lastBytes = 0L
    private val refresh = object : Runnable {
        override fun run() {
            monitorView?.text = stats()
            main.postDelayed(this, 1000)
        }
    }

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
                CROSSHAIR -> showCrosshair(intent.getIntExtra("color", 0xFFFF2A2A.toInt()))
                MONITOR -> showMonitor()
                CLICKER -> showClicker()
                OFF -> hide(intent.getStringExtra("kind") ?: ALL)
                else -> hide(ALL)
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Allow SPLASM to display over other apps", Toast.LENGTH_LONG).show()
        }
        update()
        return START_NOT_STICKY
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
        onChange?.invoke()
        if (!crosshair && !monitor && !clicker) stopSelf()
    }

    private fun hide(kind: String) {
        if (kind == CROSSHAIR || kind == ALL) {
            crosshairView?.let { windows.removeView(it) }
            crosshairView = null
        }
        if (kind == MONITOR || kind == ALL) {
            main.removeCallbacks(refresh)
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

    private fun showMonitor() {
        hide(MONITOR)
        val view = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 10f
            typeface = android.graphics.Typeface.MONOSPACE
            setBackgroundColor(0xB0101013.toInt())
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        val place = params(-2, -2, touchable = true).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(24)
            y = dp(24)
        }
        windows.addView(view, place)
        monitorView = view
        drag(view, place)
        lastBytes = TrafficStats.getTotalRxBytes() + TrafficStats.getTotalTxBytes()
        refresh.run()
    }

    private fun stats(): String {
        val memory = ActivityManager.MemoryInfo()
        getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        val gigabyte = 1024.0 * 1024 * 1024
        val cpu = (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { core ->
            runCatching {
                File("/sys/devices/system/cpu/cpu$core/cpufreq/scaling_cur_freq").readText().trim().toLong() / 1000
            }.getOrNull()
        }.maxOrNull()
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val heat = (battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
        val hertz = getSystemService(DisplayManager::class.java).getDisplay(0).refreshRate.roundToInt()
        val bytes = TrafficStats.getTotalRxBytes() + TrafficStats.getTotalTxBytes()
        val speed = maxOf(0L, bytes - lastBytes) / 1024
        lastBytes = bytes
        return String.format(
            Locale.US,
            "RAM  %.1f / %.1f GB\nCPU  %s\nBAT  %d%%  %.0f°C\nROM  %.1f GB free\nHZ   %d\nNET  %d KB/s",
            (memory.totalMem - memory.availMem) / gigabyte, memory.totalMem / gigabyte,
            if (cpu == null) "n/a" else "$cpu MHz", level, heat,
            StatFs(Environment.getDataDirectory().path).availableBytes / gigabyte, hertz, speed
        )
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
            this, 1, Intent(this, OverlayService::class.java).setAction(OFF), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, "overlays")
            .setSmallIcon(R.drawable.ic_notification)
            .setLargeIcon(BitmapFactory.decodeResource(resources, R.drawable.notification_large))
            .setContentTitle("SPLASM overlay is on")
            .setContentText("Tap Stop to close it.")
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
