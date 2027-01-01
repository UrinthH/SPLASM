package com.urinthh.splasm

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.BatteryManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSettings
import java.io.File
import java.time.Duration

/** Draws the real screens at the size of a 720x1612 phone held sideways. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w806dp-h360dp-land-xhdpi")
class ScreensTest {

    private val context: Application = ApplicationProvider.getApplicationContext()

    private fun background() = javaClass.getResourceAsStream("/bg.jpg")!!.use { BitmapFactory.decodeStream(it) }

    private fun later(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    private fun save(view: View, name: String, behind: Bitmap?) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(1612, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, 1612, 720)
        val bitmap = Bitmap.createBitmap(1612, 720, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFF202028.toInt())
        behind?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        view.draw(canvas)
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun appScreen() {
        ShadowSettings.setCanDrawOverlays(true)
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible().get()
        later(4000)
        val root = (activity.findViewById<ViewGroup>(android.R.id.content)).getChildAt(0) as ViewGroup
        // a video cannot be drawn here, so a still frame of it stands in
        root.getChildAt(0).visibility = View.GONE
        root.addView(ImageView(activity).apply {
            setImageBitmap(background())
            scaleType = ImageView.ScaleType.CENTER_CROP
        }, 0)
        save(root, "app", null)
    }

    @Test
    fun panel() {
        @Suppress("DEPRECATION")
        context.sendStickyBroadcast(
            Intent(Intent.ACTION_BATTERY_CHANGED)
                .putExtra(BatteryManager.EXTRA_LEVEL, 76)
                .putExtra(BatteryManager.EXTRA_TEMPERATURE, 352)
        )
        val host = object : GamePanel.Host {
            override var monitorOn = true
            override var crosshairOn = false
            override fun monitor(on: Boolean) {
                monitorOn = on
            }

            override fun crosshair(on: Boolean) {
                crosshairOn = on
            }

            override fun changed() = Unit
        }
        val panel = GamePanel(context, context.getSystemService(WindowManager::class.java), BoostControl {}, host)
        panel.showHandle()
        panel.open()
        later(2000)
        val field = GamePanel::class.java.getDeclaredField("window")
        field.isAccessible = true
        save(field.get(panel) as View, "panel", background())
        panel.remove()
    }
}
