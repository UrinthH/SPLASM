package com.urinthh.splasm

import android.app.Activity
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import java.util.concurrent.Executors
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var video: TextureView
    private var player: ExoPlayer? = null
    private var position = 0L
    private var introDone = false

    private lateinit var ui: FrameLayout
    private lateinit var selector: ScrollView
    private lateinit var slots: LinearLayout
    private lateinit var launchButton: LaunchButton
    private var games: List<Game> = emptyList()
    private var selected: String? = null
    private var started = false
    private var pendingLaunch: Runnable? = null

    // one at a time, so switching tweaks on and off never overlaps
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var boost: Boost
    private lateinit var shizuku: ShizukuLink
    private lateinit var pill: StatusPill
    private lateinit var panel: TweaksPanel
    private var restoring = false

    private val showVideo = Runnable {
        introDone = true
        player?.play()
        video.animate().alpha(1f).setDuration(1000L).start()
        ui.visibility = View.VISIBLE
        ui.animate().alpha(1f).setDuration(1000L).start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Draw behind the camera cutout too, so there is no black strip at the top.
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    if (Build.VERSION.SDK_INT >= 30) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        video = TextureView(this).apply { alpha = 0f }
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            clipChildren = true
            addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        }
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> root.post { fill() } }
        boost = Boost(applicationContext)
        shizuku = ShizukuLink(this) { onShizukuChange() }
        buildControls()
        setContentView(root)
        shizuku.start()
    }

    override fun onDestroy() {
        shizuku.stop()
        worker.shutdown()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (panel.isOpen) panel.close() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun onShizukuChange() {
        val green = 0xFF35E07A.toInt()
        val amber = 0xFFFFB020.toInt()
        val grey = 0xFF8A8A92.toInt()
        val (text, color) = when (shizuku.state) {
            ShizukuLink.State.NOT_INSTALLED -> "GET SHIZUKU" to grey
            ShizukuLink.State.NOT_RUNNING -> "SHIZUKU IS OFF · TAP TO OPEN" to amber
            ShizukuLink.State.OUTDATED -> "UPDATE SHIZUKU" to amber
            ShizukuLink.State.NEEDS_PERMISSION -> "TAP TO ALLOW SHIZUKU" to amber
            ShizukuLink.State.CONNECTING -> "CONNECTING…" to amber
            ShizukuLink.State.CONNECTED -> "SHIZUKU CONNECTED" to green
        }
        val owed = boost.pending && shizuku.state != ShizukuLink.State.CONNECTED
        pill.show(if (owed) "START SHIZUKU TO RESTORE SETTINGS" else text, color)
        panel.setNote(
            if (shizuku.state == ShizukuLink.State.CONNECTED) "Shizuku connected."
            else "Connect Shizuku with the bar at the bottom. Without it, only background clearing works, on Android 13 or older."
        )
        if (started) restoreTweaks()
    }

    /** Switches the tweaks off again once you are back from the game. */
    private fun restoreTweaks() {
        val shell = shizuku.service ?: return
        if (pendingLaunch != null || restoring || !boost.pending) return
        restoring = true
        worker.execute {
            val done = runCatching { boost.restore(shell) }.getOrDefault(false)
            runOnUiThread {
                restoring = false
                if (!isDestroyed) toast(if (done) "Tweaks switched off" else "Some settings could not be restored yet")
            }
        }
    }

    private fun toast(message: String) = Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()

    private fun describe(report: BoostReport): String {
        val on = "${report.applied.size} tweak${if (report.applied.size == 1) "" else "s"} on"
        return if (report.failed.isEmpty()) on else "$on. Not working here: ${report.failed.joinToString { it.title }}"
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    /** The game selector on the left and the launch button near the bottom. */
    private fun buildControls() {
        selected = getPreferences(MODE_PRIVATE).getString("game", null)
        ui = FrameLayout(this).apply {
            alpha = 0f
            visibility = View.INVISIBLE
            clipChildren = false
        }
        slots = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            setPadding(dp(4), 0, dp(4), 0)
        }
        selector = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(slots)
        }
        val left = FrameLayout.LayoutParams(dp(72), dp(4 * 64), Gravity.START or Gravity.CENTER_VERTICAL)
        left.leftMargin = dp(14)
        ui.addView(selector, left)

        launchButton = LaunchButton(this)
        launchButton.setOnClickListener { optimizeAndLaunch() }
        // The space under the button is kept for the Shizuku connector.
        val bottom = FrameLayout.LayoutParams(dp(296), dp(68), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        bottom.bottomMargin = dp(60)
        ui.addView(launchButton, bottom)
        pill = StatusPill(this)
        pill.setOnClickListener {
            if (shizuku.state == ShizukuLink.State.CONNECTED) panel.open() else shizuku.fix()
        }
        val foot = FrameLayout.LayoutParams(dp(270), dp(34), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        foot.bottomMargin = dp(12)
        ui.addView(pill, foot)

        panel = TweaksPanel(this, boost)
        val tweaks = TweaksButton(this)
        tweaks.setOnClickListener { panel.open() }
        val right = FrameLayout.LayoutParams(dp(64), dp(64), Gravity.END or Gravity.CENTER_VERTICAL)
        right.rightMargin = dp(14)
        ui.addView(tweaks, right)
        ui.addView(panel, FrameLayout.LayoutParams(-1, -1))
        root.addView(ui, FrameLayout.LayoutParams(-1, -1))

        // Keep the selector clear of the camera cutout.
        root.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 28) {
                val cutout = insets.displayCutout?.safeInsetLeft ?: 0
                left.leftMargin = maxOf(dp(14), cutout + dp(2))
                selector.layoutParams = left
                val other = insets.displayCutout?.safeInsetRight ?: 0
                right.rightMargin = maxOf(dp(14), other + dp(2))
                tweaks.layoutParams = right
                panel.setCutout(other)
            }
            insets
        }
        showGames(emptyList(), searching = true)
    }

    private fun loadGames() = thread {
        val found = GameFinder.find(applicationContext)
        runOnUiThread { if (!isDestroyed) showGames(found) }
    }

    private fun showGames(found: List<Game>, searching: Boolean = false) {
        games = found
        slots.removeAllViews()
        repeat(maxOf(4, found.size)) { index ->
            val game = found.getOrNull(index)
            val tile = GameTile(this, game?.icon)
            if (game != null) {
                tile.tag = game.packageName
                tile.contentDescription = game.label
                tile.setOnClickListener { select(game.packageName) }
            }
            slots.addView(tile, LinearLayout.LayoutParams(dp(64), dp(64)))
        }
        if (searching) {
            launchButton.show("Searching for games", canLaunch = false)
            return
        }
        select(found.firstOrNull { it.packageName == selected }?.packageName ?: found.firstOrNull()?.packageName)
    }

    private fun select(packageName: String?) {
        if (pendingLaunch != null) return
        for (i in 0 until slots.childCount) {
            val tile = slots.getChildAt(i) as GameTile
            tile.chosen = packageName != null && tile.tag == packageName
        }
        val game = games.firstOrNull { it.packageName == packageName }
        if (game != null) {
            selected = game.packageName
            getPreferences(MODE_PRIVATE).edit().putString("game", game.packageName).apply()
        }
        launchButton.show(game?.label ?: "No games found", canLaunch = game != null)
    }

    private fun optimizeAndLaunch() {
        val game = games.firstOrNull { it.packageName == selected } ?: return
        if (pendingLaunch != null) return
        val intent = packageManager.getLaunchIntentForPackage(game.packageName)
        if (intent == null) {
            Toast.makeText(this, "Can't open ${game.label}", Toast.LENGTH_SHORT).show()
            loadGames()
            return
        }
        val launch = Runnable {
            pendingLaunch = null
            try {
                startActivity(intent)
            } catch (e: Exception) {
                Toast.makeText(this, "Can't open ${game.label}", Toast.LENGTH_SHORT).show()
            }
            select(game.packageName)
        }
        pendingLaunch = launch
        val shell = shizuku.service
        val clear = boost.isOn(Tweak.CLEAR) && Optimizer.canClearApps
        launchButton.showBusy(if (shell != null || clear) "OPTIMIZING…" else "LAUNCHING…")
        worker.execute {
            val message = runCatching {
                if (shell != null) {
                    describe(boost.start(shell, game.packageName))
                } else {
                    if (clear) Optimizer.clearBackgroundApps(applicationContext, game.packageName)
                    null
                }
            }.getOrElse { "Tweaks could not run. Opening the game anyway." }
            runOnUiThread {
                if (started && pendingLaunch === launch) {
                    message?.let { toast(it) }
                    root.postDelayed(launch, 500)
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    /** Hides the status and navigation bars. A swipe from the edge shows them for a moment. */
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                it.hide(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    /** Scales the video to cover the whole screen, cropping the sides. */
    private fun fill() {
        val size = player?.videoSize ?: return
        if (size.width == 0 || size.height == 0 || root.width == 0 || root.height == 0) return
        val scale = maxOf(root.width.toFloat() / size.width, root.height.toFloat() / size.height)
        video.scaleX = size.width * scale / root.width
        video.scaleY = size.height * scale / root.height
    }

    override fun onStart() {
        super.onStart()
        started = true
        loadGames()
        shizuku.refresh()
        player = ExoPlayer.Builder(this).build().also {
            it.setVideoTextureView(video)
            it.setMediaItem(MediaItem.fromUri(Uri.parse("android.resource://$packageName/${R.raw.background}")))
            it.repeatMode = Player.REPEAT_MODE_ONE
            it.addListener(object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) = fill()
            })
            it.seekTo(position)
            it.prepare()
            if (introDone) it.play() else root.postDelayed(showVideo, 2000L)
        }
    }

    override fun onStop() {
        started = false
        root.removeCallbacks(showVideo)
        pendingLaunch?.let {
            root.removeCallbacks(it)
            pendingLaunch = null
            select(selected)
        }
        player?.let {
            position = it.currentPosition
            it.release()
        }
        player = null
        super.onStop()
    }
}
