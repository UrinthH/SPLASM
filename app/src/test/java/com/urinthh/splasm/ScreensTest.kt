package com.urinthh.splasm

import android.app.Activity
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
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    private fun service(action: String) = Robolectric.buildService(
        OverlayService::class.java, Intent(context, OverlayService::class.java).setAction(action)
    ).create().startCommand(0, 1)

    /** A killed process gets no goodbye: the next service only hears "revive". */
    @Test
    fun theServiceComesBackWithWhatWasOn() {
        ShadowSettings.setCanDrawOverlays(true)
        val first = service(OverlayService.MONITOR)
        assertTrue(OverlayService.monitor)
        val second = service(OverlayService.REVIVE)
        assertTrue("the monitor was not put back", OverlayService.monitor)

        // after Stop, nothing comes back
        second.get().onStartCommand(Intent(context, OverlayService::class.java).setAction("quit"), 0, 2)
        assertFalse(KeepAlive.enabled(context))
        val third = service(OverlayService.REVIVE)
        assertFalse(OverlayService.monitor)
        third.destroy()
        second.destroy()
        first.destroy()
    }

    @Test
    fun theReportCanBeMade() {
        assertTrue(Exits.report(context).startsWith("SPLASM"))
        Exits.last(context)
    }

    /** Draws each kind of popup the way it sits on the app's screen. */
    @Test
    fun sheets() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().start().resume().visible().get()
        val root = FrameLayout(activity)
        root.addView(ImageView(activity).apply {
            setImageBitmap(background())
            scaleType = ImageView.ScaleType.CENTER_CROP
        })
        val cards = View(activity)
        root.addView(cards)
        activity.setContentView(root)
        val sheet = Sheet(activity).apply { attach(root, cards) }

        fun draw(name: String) {
            later(600)
            save(root, name, null)
        }

        val icon = activity.getDrawable(R.mipmap.ic_launcher)
        val apps = listOf("PUBGM FLASH", "Clash of Clans", "URinthH", "AHA Games", "AI Gallery", "AmpereFlow", "Brave", "Calculator",
            "Calendar", "Camera", "Chrome", "Clock")
        sheet.pick("Which game to optimize?", apps.mapIndexed { index, label ->
            Sheet.Item(label, if (index == 0) "Selected game" else if (index < 4) "Game" else null, icon, chosen = index == 0)
        }) {}
        draw("sheet-apps")

        val items = GameChoice.values().map { Sheet.Item(it.title, it.detail, chosen = it == GameChoice.NATIVE) }
        sheet.pick(
            "PUBGM FLASH", items, "Restart the game after a change. Current GPU driver: Native",
            "ANGLE does not seem to be on this phone, so choosing it may do nothing."
        ) {}
        draw("sheet-game")

        sheet.tell(
            "Keep SPLASM running", "Last time it closed: the phone ran out of memory (3 min ago).\n\n" + KeepAlive.STEPS,
            listOf("COPY REPORT" to {}, "APP SETTINGS" to {})
        )
        draw("sheet-keep")

        sheet.tick("Apps using memory", apps.take(5).map { Sheet.Item(it, "120 MB", icon) }, "STOP SELECTED") {}
        draw("sheet-memory")

        sheet.dismiss()
        later(600)
        assertFalse(sheet.shown)
    }
}
