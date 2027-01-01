package com.urinthh.splasm

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.provider.Settings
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

    private lateinit var shizuku: ShizukuLink
    private lateinit var pill: StatusPill
    private lateinit var tweaks: TweakController
    private val sheet by lazy { Sheet(this) }
    private lateinit var tweakList: TweakList
    private var allowed = false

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
        shizuku = ShizukuLink(this) { onShizukuChange() }
        tweaks = TweakController(this, { selected }, { shizuku.fix() }, { refreshCards() }, sheet)
        buildControls()
        setContentView(root)
        OverlayService.onChange = { refreshCards() }
        shizuku.start()
        // Android 13+ asks before an app may show its notification
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        }
    }

    override fun onDestroy() {
        OverlayService.onChange = null
        shizuku.stop()
        tweaks.close()
        super.onDestroy()
    }

    private fun refreshCards() = tweakList.update { tweaks.state(it) }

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
        pill.show(text, color)
        if (shizuku.state == ShizukuLink.State.CONNECTED && !allowed && KeepAlive.enabled(this)) {
            allowed = true
            thread { KeepAlive.allow(applicationContext) }
        }
        refreshCards()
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

        // the app's name, in the open space over the middle of the background
        val name = FrameLayout.LayoutParams(dp(290), dp(84), Gravity.CENTER)
        name.bottomMargin = dp(132)
        ui.addView(Wordmark(this), name)

        launchButton = LaunchButton(this)
        launchButton.setOnClickListener { optimizeAndLaunch() }
        // The space under the button is kept for the Shizuku connector.
        val bottom = FrameLayout.LayoutParams(dp(296), dp(68), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        bottom.bottomMargin = dp(60)
        ui.addView(launchButton, bottom)
        pill = StatusPill(this)
        pill.setOnClickListener { shizuku.fix() }
        val foot = FrameLayout.LayoutParams(dp(270), dp(34), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        foot.bottomMargin = dp(12)
        ui.addView(pill, foot)

        tweakList = TweakList(this, { tweaks.tap(it) }, { tweaks.reset(it) }, { tweaks.resetAll() })
        val right = FrameLayout.LayoutParams(dp(230), -1, Gravity.END)
        right.rightMargin = dp(12)
        right.topMargin = dp(6)
        right.bottomMargin = dp(6)
        ui.addView(tweakList, right)
        // as wide as fits beside the launch button
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val space = (root.width - dp(296)) / 2 - right.rightMargin - dp(8)
            val wanted = space.coerceIn(dp(190), dp(270))
            if (right.width != wanted) {
                right.width = wanted
                root.post { tweakList.layoutParams = right }
            }
        }
        root.addView(ui, FrameLayout.LayoutParams(-1, -1))
        sheet.attach(root, ui)

        // Keep the selector clear of the camera cutout.
        root.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 28) {
                val cutout = insets.displayCutout?.safeInsetLeft ?: 0
                left.leftMargin = maxOf(dp(14), cutout + dp(2))
                selector.layoutParams = left
                val other = insets.displayCutout?.safeInsetRight ?: 0
                right.rightMargin = maxOf(dp(12), other + dp(2))
                tweakList.layoutParams = right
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
        val connected = Shell.connected
        launchButton.showBusy(if (connected || Optimizer.canClearApps) "OPTIMIZING…" else "LAUNCHING…")
        thread {
            runCatching {
                if (connected) Shell.exec("cmd activity kill-all")
                else Optimizer.clearBackgroundApps(applicationContext, game.packageName)
            }
            runOnUiThread { if (started && pendingLaunch === launch) root.postDelayed(launch, 500) }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (sheet.shown) return sheet.dismiss()
        @Suppress("DEPRECATION")
        super.onBackPressed()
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
        visible = true
        loadGames()
        OverlayService.pauseClicker()
        if (KeepAlive.enabled(this)) runCatching { OverlayService.start(this, OverlayService.GUARD) }
        OverlayService.appVisible(true)
        if (PanelPrefs.enabled(this) && Settings.canDrawOverlays(this)) {
            runCatching { OverlayService.start(this, OverlayService.PANEL) }
        }
        refreshCards()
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
        visible = false
        OverlayService.appVisible(false)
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

    companion object {
        /** True while SPLASM itself is on screen. */
        @Volatile
        var visible = false
    }
}
