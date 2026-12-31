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
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var video: TextureView
    private var player: ExoPlayer? = null
    private var position = 0L
    private var introDone = false

    private val showVideo = Runnable {
        introDone = true
        player?.play()
        video.animate().alpha(1f).setDuration(1000L).start()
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
        setContentView(root)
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
        root.removeCallbacks(showVideo)
        player?.let {
            position = it.currentPosition
            it.release()
        }
        player = null
        super.onStop()
    }
}
