package com.urinthh.splasm

import android.annotation.SuppressLint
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
import android.media.AudioManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/** Keeps SPLASM running, and draws the Game Panel, crosshair, monitor and auto tapper over other apps. */
class OverlayService : Service() {

    companion object {
        const val CROSSHAIR = "crosshair"
        const val MONITOR = "monitor"
        const val CLICKER = "clicker"
        /** Sent by the helper inside Shizuku after the phone closed SPLASM. */
        const val REVIVE = "revive"

        /** Lives as long as SPLASM's process, so the helper can tell when that ends. */
        private val alive by lazy { Binder() }

        /** The swipe bar of the Game Panel. */
        const val PANEL = "panel"

        /** The swipe bar, with the panel pulled out. */
        const val OPEN = "open"

        /** Draws nothing: only keeps SPLASM running. */
        const val GUARD = "guard"

        /** Every overlay and the booster. Keep running and the swipe bar are left as they are. */
        const val ALL = "all"
        private const val OFF = "off"
        private const val QUIT = "quit"

        var crosshair = false
            private set
        var monitor = false
            private set
        var clicker = false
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

        /** The swipe bar stays out of the way while SPLASM is on screen. */
        fun appVisible(visible: Boolean) {
            instance?.panel?.setHandleVisible(!visible)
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
    private var restored = false
    private var gameNames: Array<String>? = null
    private var finding = false
    private var closing = false
    private var shizuku: ShizukuLink? = null
    private var modes: Any? = null
    private val boost = BoostControl {}
    private lateinit var panel: GamePanel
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
        panel = GamePanel(this, windows, boost, object : GamePanel.Host {
            override val monitorOn get() = monitorView != null
            override val crosshairOn get() = crosshairView != null

            override fun monitor(on: Boolean) {
                if (on) showMonitor() else hide(MONITOR)
                update()
            }

            override fun crosshair(on: Boolean) {
                if (on) showCrosshair(PanelPrefs.of(this@OverlayService).getInt("color", 0xFFFF2A2A.toInt()))
                else hide(CROSSHAIR)
                update()
            }

            override fun changed() = update()
        })
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        // the monitor needs Shizuku even when the app's screen is closed
        shizuku = ShizukuLink(this) { main.post { protect() } }.also {
            runCatching {
                it.start()
                it.refresh()
            }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val listener = AudioManager.OnModeChangedListener { mode ->
                if (mode == AudioManager.MODE_IN_COMMUNICATION) main.postDelayed(::keepCallLoud, 800)
            }
            getSystemService(AudioManager::class.java).addOnModeChangedListener(mainExecutor, listener)
            modes = listener
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification())
        }
        try {
            if (!restored) {
                restored = true
                if (intent?.action != QUIT && intent?.action != OFF) restore()
            }
            when (intent?.action) {
                CROSSHAIR -> {
                    val color = intent.getIntExtra("value", 0xFFFF2A2A.toInt())
                    PanelPrefs.of(this).edit().putInt("color", color).apply()
                    showCrosshair(color)
                }
                MONITOR -> showMonitor()
                CLICKER -> showClicker()
                PANEL -> showPanel()
                OPEN -> {
                    showPanel()
                    panel.open()
                }
                GUARD -> {
                    guard = true
                }
                // back after the phone closed SPLASM, in the middle of a game
                REVIVE -> if (intent.getBooleanExtra("open", false) && PanelPrefs.enabled(this)) {
                    showPanel()
                    panel.open()
                }
                OFF -> {
                    val kind = intent.getStringExtra("kind") ?: ALL
                    // without the panel there is no slider left to switch the boost off
                    if (kind == ALL || kind == PANEL) normalSound()
                    if (kind == PANEL) panel.remove() else hide(kind)
                }
                QUIT -> {
                    KeepAlive.set(this, false)
                    normalSound()
                    panel.remove()
                    hide(ALL)
                    hide(GUARD)
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Allow SPLASM to display over other apps", Toast.LENGTH_LONG).show()
        }
        update()
        return if (guard || panel.shown) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        closing = true
        shizuku?.stop()
        panel.remove()
        boost.detach()
        hide(ALL)
        unregisterReceiver(screenOff)
        if (Build.VERSION.SDK_INT >= 31) {
            (modes as? AudioManager.OnModeChangedListener)?.let {
                getSystemService(AudioManager::class.java).removeOnModeChangedListener(it)
            }
        }
        instance = null
        update()
        super.onDestroy()
    }

    private fun update() {
        crosshair = crosshairView != null
        monitor = monitorView != null
        clicker = marker != null
        onChange?.invoke()
        if (closing) return
        saved().edit().putBoolean("monitor", monitor).putBoolean("crosshair", crosshair).putInt("boot", boot()).apply()
        protect()
        if (!crosshair && !monitor && !clicker && !boost.running && !panel.shown && !guard) {
            // stopping on purpose, so nothing should start it again
            runCatching { Shell.service?.unguard() }
            runCatching { Shell.service?.watch(emptyArray(), false) }
            stopSelf()
        }
    }

    private fun hide(kind: String) {
        if (kind == CROSSHAIR || kind == ALL) {
            crosshairView?.let { windows.removeView(it) }
            crosshairView = null
        }
        if (kind == GUARD) guard = false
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

    private fun saved() = getSharedPreferences("overlays", Context.MODE_PRIVATE)

    private fun boot() = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, 0)

    /** A new process (after the phone closed SPLASM) puts back what was on. Not after a restart of the phone. */
    private fun restore() {
        guard = KeepAlive.enabled(this)
        if (PanelPrefs.enabled(this)) showPanel()
        if (saved().getInt("boot", -1) != boot()) return
        if (saved().getBoolean("monitor", false)) showMonitor()
        if (saved().getBoolean("crosshair", false)) {
            showCrosshair(PanelPrefs.of(this).getInt("color", 0xFFFF2A2A.toInt()))
        }
        restoreBoost()
    }

    /** Asks the helper inside Shizuku to start SPLASM again if the phone closes it. */
    private fun protect() {
        val helper = Shell.service ?: return
        runCatching { if (KeepAlive.enabled(this)) helper.guard(alive) else helper.unguard() }
        watch(helper)
    }

    /** Tells the watcher inside Shizuku which apps are games, and whether to free memory for them. */
    private fun watch(helper: IShellService) {
        val names = gameNames
        if (names == null) {
            if (finding) return
            finding = true
            thread {
                gameNames = runCatching {
                    GameFinder.launchableApps(applicationContext).filter { GameFinder.isGame(it) }.map { it.packageName }
                }.getOrDefault(emptyList()).toTypedArray()
                main.post {
                    finding = false
                    if (!closing) protect()
                }
            }
            return
        }
        val wanted = PanelPrefs.autoFree(this) && (guard || panel.shown || monitor || crosshair)
        runCatching { helper.watch(names, wanted) }
    }

    private fun showPanel() {
        if (!Settings.canDrawOverlays(this)) return
        panel.showHandle()
        panel.setHandleVisible(!MainActivity.visible)
    }

    /** A booster that ran inside SPLASM starts again. One inside Shizuku never stopped. */
    private fun restoreBoost() {
        val saved = getSharedPreferences("volume", Context.MODE_PRIVATE)
        if (saved.getBoolean("on", false) && !saved.getBoolean("stays", false)) {
            boost.start(
                saved.getInt("mode", VolumeBoost.SMART), saved.getInt("level", 10), saved.getInt("voice", 0),
                keep = false
            )
        }
    }

    /** Voice chat just started, or the sound moved to your earphones: keep the call volume up. */
    private fun keepCallLoud() {
        val saved = getSharedPreferences("volume", Context.MODE_PRIVATE)
        if (saved.getBoolean("on", false) && saved.getBoolean("call", true)) CallVolume(this).raise()
    }

    private fun normalSound() {
        boost.stop()
        // your own voice again, too
        runCatching { Shell.service?.voiceStop() }
        CallVolume(this).restore()
        getSharedPreferences("volume", Context.MODE_PRIVATE).edit().putBoolean("on", false).apply()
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
