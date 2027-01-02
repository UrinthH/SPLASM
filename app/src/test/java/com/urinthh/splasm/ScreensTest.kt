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
import android.widget.TextView
import org.junit.Assert.assertEquals
import java.util.concurrent.CopyOnWriteArrayList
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

    /** Stands in for the service in Shizuku and notes what the voice page asks of it. */
    private class FakeShizuku : IShellService.Stub() {
        val calls = CopyOnWriteArrayList<String>()
        @Volatile var voice = ""

        override fun destroy() = Unit
        override fun guard(app: android.os.IBinder?) = Unit
        override fun unguard() = Unit
        override fun exec(command: String?) = "0\n"
        override fun boost(mode: Int, level: Int, voice: Int) = "ok|"
        override fun boostLevels(level: Int, voice: Int) = Unit
        override fun stopBoost() = Unit
        override fun boostState() = ""
        override fun boostNote() = ""
        override fun boostDetails() = ""
        override fun voiceStart(voice: Int, uids: IntArray?, method: Int): String {
            calls.add("start $voice $method")
            this.voice = "$voice|$method|live"
            return ""
        }
        override fun voiceSet(voice: Int) {
            calls.add("set $voice")
            this.voice = "$voice|1|live"
        }
        override fun voiceStop() {
            calls.add("stop")
            voice = ""
        }
        override fun voiceState() = voice
        override fun voiceRecord(seconds: Int): String {
            calls.add("record $seconds")
            return "ok|9000"
        }
        override fun voicePlay(voice: Int) {
            calls.add("play $voice")
        }
        override fun voiceDetails() = ""
        override fun watch(games: Array<out String>?, free: Boolean) {
            if (!free) calls.add("watch off")
        }
        override fun watchState() = "2|150"
    }

    private fun find(view: View, matches: (View) -> Boolean): View? {
        if (matches(view)) return view
        if (view !is ViewGroup) return null
        return (0 until view.childCount).firstNotNullOfOrNull { find(view.getChildAt(it), matches) }
    }

    private fun words(root: View, text: String) = find(root) { it is TextView && it.text.toString() == text }!!

    /** Work handed to another thread, then its answer on the screen. */
    private fun settle() {
        Thread.sleep(500)
        later(200)
    }

    @Test
    fun voicePage() {
        val fake = FakeShizuku()
        Shell.service = fake
        val host = object : GamePanel.Host {
            override val monitorOn = false
            override val crosshairOn = false
            override fun monitor(on: Boolean) = Unit
            override fun crosshair(on: Boolean) = Unit
            override fun changed() = Unit
        }
        val panel = GamePanel(context, context.getSystemService(WindowManager::class.java), BoostControl {}, host)
        panel.showHandle()
        panel.open()
        later(2000)
        val field = GamePanel::class.java.getDeclaredField("window")
        field.isAccessible = true
        val window = field.get(panel) as View
        save(window, "panel-tools", background())

        find(window) { it.contentDescription == "Voice" }!!.performClick()
        later(600)
        save(window, "panel-voice", background())

        words(window, "● TEST MY VOICE").performClick()
        settle()
        words(window, "Robot").performClick()
        settle()
        words(window, "USE IN GAME").performClick()
        settle()
        words(window, "Deep").performClick()
        settle()
        later(2000)
        save(window, "panel-voice-on", background())
        words(window, "ON · TAP TO TURN OFF").performClick()
        settle()
        val robot = Voice.ROBOT.ordinal
        val asked = listOf("record 3", "play 0", "play $robot", "start $robot 1", "set ${Voice.DEEP.ordinal}", "stop")
        assertEquals(asked, fake.calls.filter { it != "watch off" })

        panel.remove()
        Shell.service = null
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

    /** Killed in the middle of a game, the panel comes back open. */
    @Test
    fun thePanelOpensAfterARevivalInAGame() {
        ShadowSettings.setCanDrawOverlays(true)
        fun window(open: Boolean): Any? {
            val intent = Intent(context, OverlayService::class.java).setAction(OverlayService.REVIVE).putExtra("open", open)
            val service = Robolectric.buildService(OverlayService::class.java, intent).create().startCommand(0, 1)
            later(1000)
            val panel = OverlayService::class.java.getDeclaredField("panel").apply { isAccessible = true }.get(service.get())
            val found = GamePanel::class.java.getDeclaredField("window").apply { isAccessible = true }.get(panel)
            service.destroy()
            return found
        }
        assertTrue("the panel did not open", window(true) != null)
        assertTrue("the panel opened outside a game", window(false) == null)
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
