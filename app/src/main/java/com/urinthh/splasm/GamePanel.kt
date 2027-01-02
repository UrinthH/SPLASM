package com.urinthh.splasm

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** What the app screen and the background service both need to know about the panel. */
object PanelPrefs {
    fun of(context: Context): SharedPreferences = context.getSharedPreferences("panel", Context.MODE_PRIVATE)

    /** On unless you switch it off. */
    fun enabled(context: Context): Boolean = of(context).getBoolean("enabled", true)

    fun setEnabled(context: Context, on: Boolean) = of(context).edit().putBoolean("enabled", on).apply()

    /** Free memory by itself when it runs low in a game. On unless you switch it off. */
    fun autoFree(context: Context): Boolean = of(context).getBoolean("autofree", true)

    fun setAutoFree(context: Context, on: Boolean) = of(context).edit().putBoolean("autofree", on).apply()
}

private const val FREE = "Auto Free"

/** The swipe bar and the panel it pulls out, drawn over games by the background service. */
class GamePanel(
    private val context: Context,
    private val windows: WindowManager,
    private val boost: BoostControl,
    private val host: Host
) {
    /** The overlays the service draws, which the panel switches. */
    interface Host {
        val monitorOn: Boolean
        val crosshairOn: Boolean
        fun monitor(on: Boolean)
        fun crosshair(on: Boolean)
        fun changed()
    }

    private val density = context.resources.displayMetrics.density
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val tweaks = context.getSharedPreferences("tweaks", Context.MODE_PRIVATE)
    private val booster = Booster(
        exec = Shell::exec,
        load = { tweaks.getString("undo", "").orEmpty() },
        save = { tweaks.edit().putString("undo", it).commit() }
    )
    private val sound = context.getSharedPreferences("volume", Context.MODE_PRIVATE)
    private val call = CallVolume(context)

    private var handle: EdgeHandle? = null
    private var handleParams: WindowManager.LayoutParams? = null
    private var awake = false

    // the open panel
    private var window: FrameLayout? = null
    private var scrim: View? = null
    private var drawer: View? = null
    private var drawerWidth = 0
    private var progress = 0f
    private var slide: ValueAnimator? = null
    private var player: ExoPlayer? = null
    private var shizuku: ShizukuLink? = null
    private var profiles: ProfileBar? = null
    private var caption: TextView? = null
    private val stats = mutableListOf<TextView>()
    private val tools = mutableMapOf<String, ToolTile>()
    private var gameLevel: Level? = null
    private var callLevel: Level? = null
    private var modeChip: TextView? = null
    private var callChip: TextView? = null
    private var staysChip: TextView? = null
    private var note: TextView? = null
    private var voicePage: VoicePage? = null
    private var front: View? = null
    private var switching = false

    val shown: Boolean get() = handle != null

    private val tick = object : Runnable {
        override fun run() {
            if (window == null) return
            showStats()
            if (boost.running) boost.refresh()
            showSound()
            showVoiceState()
            showWatcher()
            main.postDelayed(this, 1500)
        }
    }

    private fun dp(value: Int) = context.panelDp(value)

    private fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    private fun params(width: Int, height: Int, extra: Int) = WindowManager.LayoutParams(
        width, height, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or extra,
        PixelFormat.TRANSLUCENT
    ).apply {
        if (Build.VERSION.SDK_INT >= 28) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
    }

    // ---- the swipe bar ----

    fun showHandle() {
        if (handle != null) return
        val view = EdgeHandle(context, ::drag, ::release)
        val place = params(dp(24), dp(112), WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        place.gravity = Gravity.TOP or Gravity.START
        place.y = dp(60)
        windows.addView(view, place)
        handle = view
        handleParams = place
    }

    /** Hidden while SPLASM itself is on screen, where it would sit on the game list. */
    fun setHandleVisible(visible: Boolean) {
        val view = handle ?: return
        val place = handleParams ?: return
        view.visibility = if (visible) View.VISIBLE else View.GONE
        place.flags = if (visible) place.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else place.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        windows.updateViewLayout(view, place)
    }

    /** Takes away the bar and the panel. A booster inside Shizuku carries on. */
    fun remove() {
        destroy()
        handle?.let { windows.removeView(it) }
        handle = null
        handleParams = null
        awake = false
    }

    private fun drag(dx: Float) {
        if (window == null) {
            if (dx < 8 * density) return
            build()
        }
        slide?.cancel()
        place(dx / drawerWidth)
    }

    private fun release(dx: Float, speed: Float) {
        if (window == null) return
        if (speed > 350 * density || (progress > 0.3f && speed > -350 * density)) animate(1f) else close()
    }

    // ---- opening and closing ----

    fun open() {
        if (window == null) build()
        animate(1f)
    }

    fun close() {
        if (window != null) animate(0f) { destroy() }
    }

    private fun place(value: Float) {
        progress = value.coerceIn(0f, 1f)
        drawer?.translationX = -(drawerWidth + (drawer?.left ?: 0) + dp(20)) * (1 - progress)
        scrim?.alpha = progress
    }

    private fun animate(target: Float, end: () -> Unit = {}) {
        slide?.cancel()
        var stopped = false
        slide = ValueAnimator.ofFloat(progress, target).apply {
            duration = 240
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { place(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    stopped = true
                }

                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!stopped) end()
                }
            })
            start()
        }
    }

    private fun destroy() {
        val view = window ?: return
        window = null
        slide?.cancel()
        slide = null
        main.removeCallbacks(tick)
        player?.release()
        player = null
        shizuku?.stop()
        shizuku = null
        windows.removeView(view)
        scrim = null
        drawer = null
        profiles = null
        caption = null
        stats.clear()
        tools.clear()
        gameLevel = null
        callLevel = null
        modeChip = null
        callChip = null
        staysChip = null
        note = null
        voicePage = null
        front = null
        progress = 0f
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun build() {
        val screen = context.resources.displayMetrics
        val width = minOf(dp(372), screen.widthPixels - dp(24))
        drawerWidth = width

        val root = FrameLayout(context)
        val shade = View(context).apply {
            setBackgroundColor(0x73000000)
            alpha = 0f
            setOnClickListener { close() }
        }
        root.addView(shade, FrameLayout.LayoutParams(-1, -1))

        val body = PanelBody(context) { close() }
        body.addView(ImageView(context).apply {
            setImageResource(R.drawable.panel_poster)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }, FrameLayout.LayoutParams(-1, -1))
        val video = TextureView(context).apply { isOpaque = false }
        body.addView(video, FrameLayout.LayoutParams(-1, -1))
        // keeps the words easy to read over the moving background
        body.addView(View(context).apply { setBackgroundColor(0x8C000000.toInt()) }, FrameLayout.LayoutParams(-1, -1))
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(pages())
        }
        body.addView(scroll, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL).apply {
            setMargins(dp(9), dp(9), dp(9), dp(9))
        })

        val holder = FrameLayout(context)
        holder.addView(body, FrameLayout.LayoutParams(width, -1))
        holder.addView(CloseTab(context).apply {
            contentDescription = "Close panel"
            setOnClickListener { close() }
        }, FrameLayout.LayoutParams(dp(34), dp(44), Gravity.CENTER_VERTICAL).apply { leftMargin = width - dp(24) })
        val spot = FrameLayout.LayoutParams(width + dp(12), -1).apply {
            topMargin = dp(2)
            bottomMargin = dp(2)
        }
        root.addView(holder, spot)
        // keep clear of the camera hole
        root.setOnApplyWindowInsetsListener { _, insets ->
            val cutout = if (Build.VERSION.SDK_INT >= 28) insets.displayCutout?.safeInsetLeft ?: 0 else 0
            if (spot.leftMargin != cutout) {
                spot.leftMargin = cutout
                holder.layoutParams = spot
            }
            insets
        }

        scrim = shade
        drawer = holder
        window = root
        windows.addView(root, params(-1, -1, WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED))
        place(0f)
        play(video)

        if (!Shell.connected) {
            shizuku = ShizukuLink(context) {
                main.post {
                    // the connection arrives a moment after the panel opens
                    if (window != null && !boost.running) boost.adopt()
                    refresh()
                }
            }.also {
                it.start()
                it.refresh()
            }
        }
        // a booster left running in Shizuku shows up on the slider again
        if (!boost.running) boost.adopt()
        refresh()
        tick.run()
    }

    /** The app's background, looping behind the panel for as long as it is open. */
    private fun play(video: TextureView) {
        val player = ExoPlayer.Builder(context).build()
        fun crop() {
            val size = player.videoSize
            if (size.width == 0 || video.width == 0 || video.height == 0) return
            val scale = maxOf(video.width.toFloat() / size.width, video.height.toFloat() / size.height)
            video.scaleX = size.width * scale / video.width
            video.scaleY = size.height * scale / video.height
        }
        player.setVideoTextureView(video)
        player.setMediaItem(MediaItem.fromUri(Uri.parse("android.resource://${context.packageName}/${R.raw.panel}")))
        player.repeatMode = Player.REPEAT_MODE_ONE
        player.volume = 0f
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) = crop()
        })
        video.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> video.post { crop() } }
        player.prepare()
        player.play()
        this.player = player
    }

    // ---- what is on the panel ----

    /** The tools, and the voice changer page that takes their place. */
    private fun pages(): View {
        val tools = content()
        val voice = VoicePage(context, main) { showVoicePage(false) }
        voice.view.visibility = View.GONE
        front = tools
        voicePage = voice
        return FrameLayout(context).apply {
            addView(tools)
            addView(voice.view)
        }
    }

    private fun showVoicePage(show: Boolean) {
        front?.visibility = if (show) View.GONE else View.VISIBLE
        voicePage?.view?.visibility = if (show) View.VISIBLE else View.GONE
        showVoiceState()
    }

    private fun showVoiceState() {
        val page = voicePage ?: return
        page.refresh()
        tools["voice"]?.active = page.on
    }

    private fun content(): View {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(9), dp(2), dp(9), dp(2))
        }

        val bar = ProfileBar(context, ::pick)
        profiles = bar
        column.addView(bar, LinearLayout.LayoutParams(-1, dp(40)))
        caption = text("", 10f, 0xFFFF9A9A.toInt()).apply {
            gravity = Gravity.CENTER
            maxLines = 1
        }
        column.addView(caption, LinearLayout.LayoutParams(-1, dp(15)))

        val strip = LinearLayout(context).apply { background = box(0x99000000.toInt(), 0x55FF2A2A, 6) }
        for (name in listOf("CPU MHz", "RAM USED", "TEMP", "BATTERY")) {
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            cell.addView(text(name, 7.5f, 0xFFFF5A5A.toInt()).apply {
                gravity = Gravity.CENTER
                letterSpacing = 0.12f
            })
            val value = text("--", 11f, 0xFFFFFFFF.toInt()).apply {
                gravity = Gravity.CENTER
                typeface = context.resources.getFont(R.font.orbitron_bold)
            }
            stats.add(value)
            cell.addView(value)
            strip.addView(cell, LinearLayout.LayoutParams(0, -1, 1f))
        }
        column.addView(strip, LinearLayout.LayoutParams(-1, dp(32)).apply {
            topMargin = dp(1)
            bottomMargin = dp(3)
        })

        val rows = listOf(
            listOf(
                Tool("sweep", R.drawable.ic_panel_sweep, "RAM Sweep", ::sweep),
                Tool("hud", R.drawable.ic_panel_hud, "FPS HUD", ::hud),
                Tool("aim", R.drawable.ic_panel_aim, "Aim Dot") {
                    host.crosshair(!host.crosshairOn)
                    refresh()
                },
                Tool("quiet", R.drawable.ic_panel_quiet, "Quiet") {
                    toggle("FOCUS") { booster.setting("FOCUS", "global", "heads_up_notifications_enabled", "0") }
                },
                Tool("voice", R.drawable.ic_panel_voice, "Voice") { showVoicePage(true) }
            ),
            listOf(
                Tool("awake", R.drawable.ic_panel_awake, "Stay Awake", ::stayAwake),
                Tool("light", R.drawable.ic_panel_light, "Steady Light") {
                    toggle("LIGHT") { booster.setting("LIGHT", "system", "screen_brightness_mode", "0") }
                },
                Tool("shot", R.drawable.ic_panel_shot, "Snapshot", ::snapshot),
                Tool("ping", R.drawable.ic_panel_ping, "Ping", ::ping),
                Tool("free", R.drawable.ic_panel_free, FREE, ::autoFree)
            )
        )
        for (row in rows) {
            val line = LinearLayout(context).apply { clipChildren = false }
            // a shorter row sits in the middle, its tools as wide as the others
            val spare = (rows.maxOf { it.size } - row.size) / 2f
            if (spare > 0) line.addView(View(context), LinearLayout.LayoutParams(0, 1, spare))
            for (tool in row) {
                val tile = ToolTile(context, tool.icon, tool.name, tool.run)
                tools[tool.id] = tile
                line.addView(tile, LinearLayout.LayoutParams(0, -1, 1f))
            }
            if (spare > 0) line.addView(View(context), LinearLayout.LayoutParams(0, 1, spare))
            column.addView(line, LinearLayout.LayoutParams(-1, dp(58)))
        }

        column.addView(volumeBox(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        return column
    }

    private class Tool(val id: String, val icon: Int, val name: String, val run: () -> Unit)

    private fun volumeBox(): View {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = box(0xB3000000.toInt(), 0x66FF2A2A, 8)
            setPadding(dp(8), dp(5), dp(8), dp(4))
        }
        val game = level("GAME", VolumeBoost.MAX, "Game volume boost")
        val voice = level("CALL", VolumeBoost.VOICE_MAX, "Call volume boost")
        gameLevel = game
        callLevel = voice
        box.addView(game.row, LinearLayout.LayoutParams(-1, dp(25)))
        box.addView(voice.row, LinearLayout.LayoutParams(-1, dp(25)).apply { bottomMargin = dp(2) })

        val row = LinearLayout(context)
        modeChip = chip("SMART", ::switchMode)
        callChip = chip("CALL MAX", ::toggleCall)
        staysChip = chip("STAYS ON", ::toggleStays)
        val chips = listOf(modeChip!!, callChip!!, staysChip!!, chip("REPORT", ::soundReport), chip("NORMAL", ::normal))
        for (view in chips) {
            row.addView(view, LinearLayout.LayoutParams(0, dp(22), 1f).apply {
                leftMargin = dp(2)
                rightMargin = dp(2)
            })
        }
        box.addView(row)
        note = text("", 8.5f, 0xFFA6A6AE.toInt()).apply {
            gravity = Gravity.CENTER
            maxLines = 1
        }
        box.addView(note, LinearLayout.LayoutParams(-1, dp(13)).apply { topMargin = dp(2) })
        return box
    }

    /** One slider with its name in front and its number behind. */
    private class Level(val row: View, val slider: SeekBar, val amount: TextView)

    private fun level(name: String, most: Int, about: String): Level {
        val amount = text("", 9.5f, 0xFFFF5A5A.toInt()).apply {
            typeface = context.resources.getFont(R.font.orbitron_bold)
            gravity = Gravity.END
        }
        val slider = SeekBar(context).apply {
            max = most
            progressTintList = ColorStateList.valueOf(0xFFFF2A2A.toInt())
            thumbTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
            progressBackgroundTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
            contentDescription = about
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    amount.text = decibels(value)
                    if (boost.running) boost.setLevels(gameLevel?.slider?.progress ?: 0, callLevel?.slider?.progress ?: 0)
                }

                override fun onStartTrackingTouch(bar: SeekBar) = Unit

                override fun onStopTrackingTouch(bar: SeekBar) = choose()
            })
        }
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(text(name, 9f, 0xFFFFFFFF.toInt()).apply {
            typeface = context.resources.getFont(R.font.orbitron_bold)
            letterSpacing = 0.1f
            setPadding(dp(6), 0, 0, 0)
        }, LinearLayout.LayoutParams(dp(48), -2))
        row.addView(slider, LinearLayout.LayoutParams(0, -1, 1f))
        row.addView(amount, LinearLayout.LayoutParams(dp(56), -2).apply { rightMargin = dp(6) })
        return Level(row, slider, amount)
    }

    private fun decibels(value: Int) = if (value == 0) "OFF" else "+$value dB"

    private fun text(value: String, size: Float, color: Int) = context.panelText(value, size, color)

    private fun chip(label: String, action: () -> Unit) = text(label, 9f, 0xFFFFFFFF.toInt()).apply {
        gravity = Gravity.CENTER
        light(this, false)
        setOnClickListener { action() }
    }

    private fun light(chip: TextView, on: Boolean) = context.lightUp(chip, on)

    private fun box(color: Int, edge: Int, radius: Int) = context.panelBox(color, edge, radius)

    /** Lights up what is on. */
    private fun refresh() {
        if (window == null) return
        val active = booster.active()
        tools["hud"]?.active = host.monitorOn
        tools["aim"]?.active = host.crosshairOn
        tools["quiet"]?.active = "FOCUS" in active
        tools["light"]?.active = "LIGHT" in active
        tools["awake"]?.active = awake
        if (!switching) {
            profiles?.chosen = profile()
            if (caption?.text.isNullOrEmpty()) {
                caption?.text = if (Shell.connected) "Pick a profile" else "Start Shizuku to use profiles"
            } else if (Shell.connected && caption?.text == "Start Shizuku to use profiles") {
                caption?.text = "Pick a profile"
            }
        }
        showSound()
        showWatcher()
    }

    // ---- the watcher ----

    private fun autoFree() {
        if (needsShizuku()) return
        val on = !PanelPrefs.autoFree(context)
        PanelPrefs.setAutoFree(context, on)
        host.changed()
        toast(if (on) "Auto Free on: frees memory when it runs low in a game" else "Auto Free off")
        refresh()
    }

    /** Lit while it watches, and counts the times it has stepped in. */
    private fun showWatcher() {
        val tile = tools["free"] ?: return
        val on = PanelPrefs.autoFree(context) && Shell.connected
        tile.active = on
        val times = if (on) runCatching { Shell.service?.watchState() }.getOrNull()?.substringBefore('|')?.toIntOrNull() ?: 0 else 0
        tile.label = if (times > 0) "Freed $times×" else FREE
    }

    private fun needsShizuku(): Boolean {
        if (Shell.connected) return false
        toast("Open SPLASM and connect Shizuku first")
        return true
    }

    // ---- profiles ----

    private fun profile(): Profile {
        val saved = PanelPrefs.of(context).getString("profile", null)
        val found = Profile.values().firstOrNull { it.name == saved } ?: Profile.BALANCE
        // RESET ALL in the app also ends a profile
        return if (found != Profile.BALANCE && PROFILE !in booster.active()) Profile.BALANCE else found
    }

    private fun maxHertz(): Int =
        context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            ?.supportedModes?.maxOfOrNull { it.refreshRate.roundToInt() } ?: 60

    private fun pick(profile: Profile) {
        if (switching || needsShizuku()) return
        switching = true
        profiles?.chosen = profile
        caption?.text = "Switching…"
        val hertz = maxHertz()
        worker.execute {
            val done = runCatching { applyProfile(profile, booster, hertz) }.getOrDefault(listOf("Did not work"))
            main.post {
                switching = false
                PanelPrefs.of(context).edit().putString("profile", profile.name).apply()
                caption?.text = done.joinToString(" · ")
                refresh()
                host.changed()
            }
        }
    }

    // ---- tools ----

    private fun toggle(id: String, on: () -> Boolean) {
        if (needsShizuku()) return
        worker.execute {
            val ok = runCatching { if (id in booster.active()) booster.reset(id) else on() }.getOrDefault(false)
            main.post {
                if (!ok) toast("Did not work on this phone")
                refresh()
                host.changed()
            }
        }
    }

    private fun freeMegabytes(): Long {
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        return memory.availMem / 1048576
    }

    private fun sweep() {
        if (needsShizuku()) return
        worker.execute {
            val before = freeMegabytes()
            val ok = booster.execute("cmd activity kill-all")
            Thread.sleep(700)
            val freed = freeMegabytes() - before
            main.post {
                toast(
                    if (!ok) "Did not work on this phone"
                    else if (freed > 0) "Freed $freed MB" else "Background apps closed"
                )
                showStats()
            }
        }
    }

    private fun hud() {
        if (!host.monitorOn) {
            HudReader.forgetReport(context)
            host.monitor(true)
            // get out of the way so you can see it
            close()
            return
        }
        val report = HudReader.savedReport(context)
        host.monitor(false)
        if (report != null) {
            copy("SPLASM FPS report", report)
            toast("Game FPS was not found. Report copied, paste it in your chat.")
            HudReader.forgetReport(context)
        }
        refresh()
    }

    private fun stayAwake() {
        val view = handle ?: return
        val place = handleParams ?: return
        awake = !awake
        place.flags = if (awake) place.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        else place.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
        windows.updateViewLayout(view, place)
        toast(if (awake) "Screen stays on" else "Screen can sleep again")
        refresh()
    }

    private fun snapshot() {
        if (needsShizuku()) return
        destroy()
        val bar = handle
        bar?.alpha = 0f
        main.postDelayed({
            worker.execute {
                val ok = Shell.exec("input keyevent 120").code == 0
                main.postDelayed({
                    bar?.alpha = 1f
                    if (!ok) toast("Screenshot did not work")
                }, 900)
            }
        }, 350)
    }

    private fun ping() {
        val tile = tools["ping"] ?: return
        if (tile.label == "…" || needsShizuku()) return
        tile.label = "…"
        thread {
            val average = pingAverage(Shell.exec("ping -c 4 -w 6 1.1.1.1").output)
            main.post {
                tile.label = if (average != null) "$average ms" else "No reply"
                tile.active = average != null
                main.postDelayed({
                    tile.label = "Ping"
                    tile.active = false
                }, 8000)
            }
        }
    }

    private fun showStats() {
        if (stats.size < 4) return
        val clock = (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { core ->
            runCatching {
                File("/sys/devices/system/cpu/cpu$core/cpufreq/scaling_cur_freq").readText().trim().toLong() / 1000
            }.getOrNull()
        }.maxOrNull()
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        stats[0].text = clock?.toString() ?: "--"
        stats[1].text = String.format(Locale.US, "%.1fG", (memory.totalMem - memory.availMem) / 1073741824.0)
        stats[2].text = "${(battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10}°C"
        stats[3].text = "${battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0}%"
    }

    // ---- volume boost ----

    private fun mode() = if (boost.running) boost.mode else sound.getInt("mode", VolumeBoost.SMART)

    private fun callMax() = sound.getBoolean("call", true)

    private fun keeps() = if (boost.running) boost.stays else sound.getBoolean("keep", true)

    private fun showSound() {
        val on = boost.running
        for ((level, value) in listOf(gameLevel to boost.level, callLevel to boost.voice)) {
            if (level == null || level.slider.isPressed) continue
            level.slider.progress = if (on) value else 0
            level.amount.text = decibels(if (on) value else 0)
        }
        modeChip?.let {
            it.text = if (mode() == VolumeBoost.LOUD) "LOUD" else "SMART"
            light(it, mode() == VolumeBoost.SMART)
        }
        callChip?.let {
            it.text = if (callMax()) "CALL MAX" else "CALL OFF"
            light(it, callMax())
        }
        staysChip?.text = if (keeps()) "STAYS ON" else "STAYS OFF"
        note?.text = if (on) boost.note else "Slide to boost. Loud earphones can hurt your ears."
    }

    private fun startBoost(mode: Int, game: Int, voice: Int, keep: Boolean) {
        boost.start(mode, game, voice, keep)
        sound.edit()
            .putInt("mode", mode).putInt("level", game).putInt("voice", voice).putBoolean("keep", keep)
            .putBoolean("stays", boost.stays).putBoolean("on", true).apply()
        if (callMax()) call.raise()
        showSound()
        host.changed()
    }

    /** A slider was let go. */
    private fun choose() {
        val game = gameLevel?.slider?.progress ?: return
        val voice = callLevel?.slider?.progress ?: return
        when {
            game == 0 && voice == 0 -> normal()
            boost.running -> {
                boost.setLevels(game, voice)
                sound.edit().putInt("level", game).putInt("voice", voice).apply()
                showSound()
            }
            else -> startBoost(mode(), game, voice, keeps())
        }
    }

    private fun switchMode() {
        val next = if (mode() == VolumeBoost.SMART) VolumeBoost.LOUD else VolumeBoost.SMART
        if (boost.running) startBoost(next, boost.level, boost.voice, keeps())
        else sound.edit().putInt("mode", next).apply()
        showSound()
    }

    /** Call volume at its highest while the boost is on. */
    private fun toggleCall() {
        val on = !callMax()
        sound.edit().putBoolean("call", on).apply()
        if (!on) call.restore() else if (boost.running) call.raise()
        showSound()
    }

    private fun toggleStays() {
        val keep = !keeps()
        if (boost.running) startBoost(boost.mode, boost.level, boost.voice, keep)
        else sound.edit().putBoolean("keep", keep).apply()
        showSound()
    }

    private fun normal() {
        boost.stop()
        call.restore()
        sound.edit().putBoolean("on", false).apply()
        showSound()
        host.changed()
    }

    private fun copy(label: String, text: String) =
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))

    /** What the phone's audio system says while the sound plays, to find out why a boost is not heard. */
    private fun soundReport() {
        if (needsShizuku()) return
        val about = boost.describe()
        thread {
            val dump = Shell.exec("dumpsys media.audio_flinger").output
            val text = (listOf("SPLASM sound | ${Build.MODEL} | Android ${Build.VERSION.RELEASE}", about) +
                soundLines(dump)).joinToString("\n")
            main.post {
                copy("SPLASM sound report", text)
                toast("Sound report copied. Paste it in your chat.")
            }
        }
    }
}
