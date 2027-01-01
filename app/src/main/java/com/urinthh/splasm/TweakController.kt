package com.urinthh.splasm

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** What happens when a card or its RESET is tapped. */
class TweakController(
    private val activity: Activity,
    private val selectedGame: () -> String?,
    private val connect: () -> Unit,
    private val changed: () -> Unit,
    private val sheet: Sheet
) {
    private val context = activity.applicationContext
    private val prefs = context.getSharedPreferences("tweaks", Context.MODE_PRIVATE)
    private val booster = Booster(
        exec = Shell::exec,
        load = { prefs.getString("undo", "").orEmpty() },
        save = { prefs.edit().putString("undo", it).commit() }
    )
    // one at a time, so two tweaks never change things together
    private val worker = Executors.newSingleThreadExecutor()
    private var busy: Tweak? = null
    private val results = mutableMapOf<Tweak, String>()

    init {
        // fixed performance mode ends by itself when the phone restarts
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
        if (prefs.getInt("boot", boot) != boot) booster.forget("power/fixed")
        prefs.edit().putInt("boot", boot).apply()
    }

    fun close() = worker.shutdown()

    fun state(tweak: Tweak): CardState {
        if (busy == tweak) return CardState("Working…", false)
        if (tweak == Tweak.KEEP_ALIVE) {
            val on = KeepAlive.enabled(context)
            val text = when {
                !on -> "Off"
                Shell.connected -> "On · comes back by itself"
                else -> "On · start Shizuku to auto-restart"
            }
            return CardState(text, on)
        }
        if (tweak == Tweak.PANEL) {
            if (!Settings.canDrawOverlays(context)) return CardState("Tap to turn on", false)
            val on = PanelPrefs.enabled(context)
            return CardState(if (on) "On" else "Off", on)
        }
        unavailable(tweak)?.let { return CardState(it, false) }
        val overlay = when (tweak) {
            Tweak.CROSSHAIR -> OverlayService.crosshair
            Tweak.CLICKER -> OverlayService.clicker
            else -> false
        }
        if (overlay) return CardState("Active", true)
        if (tweak.name in booster.active()) {
            val label = prefs.getString("label_${tweak.name}", null)
            return CardState(if (label == null) "Active" else "Active: $label", true)
        }
        if (tweak.needsShizuku && !Shell.connected) return CardState("Needs Shizuku", false)
        return CardState(results[tweak] ?: "Ready", false)
    }

    fun tap(tweak: Tweak) {
        if (busy != null) return toast("Wait for the current tweak to finish")
        if (unavailable(tweak) != null) return
        if (tweak == Tweak.KEEP_ALIVE) return keepRunning()
        if (tweak == Tweak.CROSSHAIR) return pickColor()
        if (tweak == Tweak.PANEL) {
            PanelPrefs.setEnabled(context, true)
            return overlay(OverlayService.OPEN)
        }
        if (!Shell.connected) return askForShizuku()
        val id = tweak.name
        when (tweak) {
            Tweak.REFRESH -> pickRefresh()
            Tweak.FIXED -> work(tweak) {
                booster.reset(PROFILE)
                booster.change(id, "power/fixed", "cmd power set-fixed-performance-mode-enabled true",
                    "cmd power set-fixed-performance-mode-enabled false")
            }
            Tweak.OPTIMIZE -> work(tweak) { booster.execute("cmd activity kill-all") }
            Tweak.NETWORK -> work(tweak) { network() }
            Tweak.TOUCH -> work(tweak) {
                listOf("long_press_timeout", "multi_press_timeout")
                    .map { booster.setting(id, "secure", it, "250") }.all { it }
            }
            Tweak.GYRO -> gyro()
            Tweak.ANIMATIONS -> work(tweak) {
                listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
                    .map { booster.setting(id, "global", it, "0.5") }.all { it }
            }
            Tweak.BLURS -> work(tweak) { booster.setting(id, "global", "disable_window_blurs", "1") }
            Tweak.FOCUS -> work(tweak) { booster.setting(id, "global", "heads_up_notifications_enabled", "0") }
            Tweak.SHADER -> pickApp("Which game to optimize?") { app, name -> gameOptions(app, name) }
            Tweak.FSTRIM -> work(tweak) { booster.execute("sm fstrim") }
            Tweak.RAM -> showMemory()
            Tweak.CACHE -> work(tweak) { booster.execute("pm trim-caches 999999999999") }
            Tweak.DNS -> pickDns()
            Tweak.CLICKER -> overlay(OverlayService.CLICKER)
            Tweak.GAME_MODE -> pickApp("Performance mode for which app?") { app, name ->
                work(tweak, name) {
                    booster.change(id, "game/$app", "cmd game mode performance $app", "cmd game mode standard $app || true")
                }
            }
            Tweak.PANEL, Tweak.KEEP_ALIVE, Tweak.CROSSHAIR -> Unit
        }
    }

    fun reset(tweak: Tweak) {
        if (busy != null) return toast("Wait for the current tweak to finish")
        when (tweak) {
            Tweak.KEEP_ALIVE -> {
                KeepAlive.set(context, false)
                OverlayService.stop(context, OverlayService.GUARD)
                if (Shell.connected) worker.execute { KeepAlive.disallow(context) }
                return changed()
            }
            Tweak.CROSSHAIR -> return OverlayService.stop(context, OverlayService.CROSSHAIR)
            Tweak.CLICKER -> return OverlayService.stop(context, OverlayService.CLICKER)
            Tweak.PANEL -> {
                PanelPrefs.setEnabled(context, false)
                OverlayService.stop(context, OverlayService.PANEL)
                return changed()
            }
            else -> Unit
        }
        if (!Shell.connected) return askForShizuku()
        putBack(tweak)
    }

    fun resetAll() {
        if (busy != null) return toast("Wait for the current tweak to finish")
        runCatching { Shell.service?.stopBoost() }
        CallVolume(context).restore()
        OverlayService.stop(context, OverlayService.ALL)
        if (booster.active().isEmpty()) return toast("Everything is reset")
        if (!Shell.connected) return askForShizuku()
        putBack(null)
    }

    private fun putBack(tweak: Tweak?) {
        busy = tweak
        changed()
        worker.execute {
            val done = runCatching { booster.reset(tweak?.name) }.getOrDefault(false)
            activity.runOnUiThread {
                busy = null
                if (tweak == null) results.clear() else results.remove(tweak)
                toast(if (done) "Reset done" else "Some settings could not be reset. Try again.")
                changed()
            }
        }
    }

    private fun unavailable(tweak: Tweak): String? = when {
        (tweak == Tweak.GAME_MODE || tweak == Tweak.BLURS) && Build.VERSION.SDK_INT < 31 -> "Needs Android 12 or newer"
        tweak == Tweak.REFRESH && rates().size < 2 -> "Your screen has one speed"
        tweak == Tweak.GYRO && sensors().getDefaultSensor(Sensor.TYPE_GYROSCOPE) == null -> "No gyroscope on this phone"
        else -> null
    }

    private fun work(tweak: Tweak, label: String? = null, action: () -> Boolean) {
        busy = tweak
        changed()
        worker.execute {
            val ok = runCatching(action).getOrDefault(false)
            activity.runOnUiThread {
                busy = null
                if (label != null) prefs.edit().putString("label_${tweak.name}", label).apply()
                results[tweak] = if (ok) "Done" else "Did not work on this phone"
                toast("${tweak.title}: ${if (ok) "done" else "did not fully work on this phone"}")
                changed()
            }
        }
    }

    private fun network(): Boolean {
        val id = Tweak.NETWORK.name
        var ok = booster.setting(id, "global", "wifi_scan_always_enabled", "0")
        ok = booster.setting(id, "global", "ble_scan_always_enabled", "0") && ok
        // leave Data Saver alone if you already had it on
        if (booster.output("cmd netpolicy get restrict-background").contains("disabled")) {
            ok = booster.change(id, "netpolicy", "cmd netpolicy set restrict-background true",
                "cmd netpolicy set restrict-background false") && ok
        }
        return ok
    }

    private fun gyro() {
        busy = Tweak.GYRO
        changed()
        worker.execute {
            if (booster.get("global", "low_power") == "1") booster.setting(Tweak.GYRO.name, "global", "low_power", "0")
            val hertz = runCatching { measureGyro() }.getOrDefault(0)
            activity.runOnUiThread {
                busy = null
                val text = "Gyroscope $hertz updates/s"
                results[Tweak.GYRO] = text
                prefs.edit().putString("label_${Tweak.GYRO.name}", "Battery Saver off, $text").apply()
                toast(text)
                changed()
            }
        }
    }

    private fun sensors() = context.getSystemService(SensorManager::class.java)

    /** Listens to the gyroscope for two seconds. Blocking. */
    private fun measureGyro(): Int {
        val gyroscope = sensors().getDefaultSensor(Sensor.TYPE_GYROSCOPE) ?: return 0
        val thread = HandlerThread("gyro").apply { start() }
        var first = 0L
        var last = 0L
        var count = 0
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (count == 0) first = event.timestamp
                last = event.timestamp
                count++
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sensors().registerListener(listener, gyroscope, SensorManager.SENSOR_DELAY_FASTEST, Handler(thread.looper))
        Thread.sleep(2000)
        sensors().unregisterListener(listener)
        thread.quitSafely()
        thread.join()
        return if (count > 1 && last > first) ((count - 1) * 1e9 / (last - first)).roundToInt() else 0
    }

    private fun rates(): List<Int> =
        context.getSystemService(DisplayManager::class.java)
            .getDisplay(Display.DEFAULT_DISPLAY)
            ?.supportedModes?.map { it.refreshRate.roundToInt() }?.distinct()?.sorted()
            ?: emptyList()

    /** What a card was last set to, while it is still on. */
    private fun chosenLabel(tweak: Tweak): String? =
        if (tweak.name in booster.active()) prefs.getString("label_${tweak.name}", null) else null

    private fun pickRefresh() {
        val rates = rates()
        val now = chosenLabel(Tweak.REFRESH)
        sheet.pick("Screen refresh rate", rates.map { Sheet.Item("$it Hz", chosen = now == "$it Hz") }) { index ->
            val hertz = rates[index]
            work(Tweak.REFRESH, "$hertz Hz") {
                booster.reset(PROFILE)
                listOf("peak_refresh_rate", "min_refresh_rate")
                    .map { booster.setting(Tweak.REFRESH.name, "system", it, "$hertz.0") }.all { it }
            }
        }
    }

    private fun pickDns() {
        val names = listOf("Cloudflare (fast, private)", "Google", "AdGuard (blocks ads)", "Quad9 (blocks harmful sites)")
        val hosts = listOf("one.one.one.one", "dns.google", "dns.adguard-dns.com", "dns.quad9.net")
        val now = chosenLabel(Tweak.DNS)
        val items = names.indices.map { Sheet.Item(names[it], hosts[it], chosen = now == hosts[it]) }
        sheet.pick("Private DNS", items) { index ->
            work(Tweak.DNS, hosts[index]) {
                booster.setting(Tweak.DNS.name, "global", "private_dns_specifier", hosts[index]) &&
                    booster.setting(Tweak.DNS.name, "global", "private_dns_mode", "hostname")
            }
        }
    }

    /** The choices for one game: precompile it, or pick which graphics driver it uses. */
    private fun gameOptions(app: String, name: String) {
        worker.execute {
            val current = driverOf(driverSetting(DRIVER_APPS), driverSetting(DRIVER_VALUES), app)
            val angle = booster.output(
                "pm path com.google.android.angle; pm path com.android.angle; " +
                    "ls /system/lib64/libEGL_angle.so /system/lib/libEGL_angle.so /vendor/lib64/egl/libEGL_angle.so"
            ).lineSequence().any { it.startsWith("package:") || it.startsWith("/") }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                val choices = GameChoice.values()
                // precompiling is a job to run, not a driver, so it is never ticked
                val items = choices.map {
                    Sheet.Item(it.title, it.detail, chosen = it != GameChoice.PRECOMPILE && it.driver == current)
                }
                val driver = when (current) {
                    "angle" -> "ANGLE"
                    "native" -> "Native"
                    else -> "System default"
                }
                val warning = "ANGLE does not seem to be on this phone, so choosing it may do nothing."
                sheet.pick(
                    name, items, "Restart the game after a change. Current GPU driver: $driver",
                    if (angle) null else warning
                ) { index ->
                    val choice = choices[index]
                    work(Tweak.SHADER, name) {
                        if (choice == GameChoice.PRECOMPILE) precompile(app) else useDriver(app, choice.driver)
                    }
                }
            }
        }
    }

    private fun driverSetting(name: String) = booster.get("global", name) ?: "null"

    /** Compiles the app's own code ahead of time. This is not its shaders. */
    private fun precompile(app: String) = booster.change(
        Tweak.SHADER.name, "compile/$app", "cmd package compile -m speed -f $app", "cmd package compile --reset $app"
    )

    private fun useDriver(app: String, driver: String?): Boolean {
        val (apps, values) = withDriver(driverSetting(DRIVER_APPS), driverSetting(DRIVER_VALUES), app, driver)
        val id = Tweak.SHADER.name
        fun put(name: String, value: String) =
            if (value.isEmpty()) booster.remove(id, "global", name) else booster.setting(id, "global", name, value)
        val first = put(DRIVER_APPS, apps)
        return put(DRIVER_VALUES, values) && first
    }

    /** A list of your apps: the game selected on the left first, then other games. */
    private fun pickApp(title: String, picked: (String, String) -> Unit) {
        val chosen = selectedGame()
        worker.execute {
            val packages = context.packageManager
            val apps = GameFinder.launchableApps(context)
                .map { Triple(it, packages.getApplicationLabel(it).toString(), GameFinder.isGame(it)) }
                .sortedWith(compareBy({ it.first.packageName != chosen }, { !it.third }, { it.second.lowercase() }))
            val items = apps.map { (app, label, game) ->
                val mine = app.packageName == chosen
                val about = if (mine) "Selected game" else if (game) "Game" else null
                Sheet.Item(label, about, packages.getApplicationIcon(app), chosen = mine)
            }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                sheet.pick(title, items) { picked(apps[it].first.packageName, apps[it].second) }
            }
        }
    }

    private fun showMemory() {
        worker.execute {
            val packages = context.packageManager
            val keep = protectedApps(context)
            val apps = GameFinder.launchableApps(context)
                .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 && it.packageName !in keep }
                .associateBy { it.packageName }
            val use = memoryUse(booster.output("ps -A -o RSS,NAME"), apps.keys).take(20)
            val items = use.map {
                val app = apps.getValue(it.first)
                Sheet.Item(packages.getApplicationLabel(app).toString(), "${it.second} MB", packages.getApplicationIcon(app))
            }
            activity.runOnUiThread {
                if (use.isEmpty()) return@runOnUiThread toast("No other apps are using memory")
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                sheet.tick("Apps using memory", items, "STOP SELECTED") { picked ->
                    val stop = picked.map { use[it].first }
                    if (stop.isNotEmpty()) work(Tweak.RAM) { stop.map { booster.execute("am force-stop $it") }.all { it } }
                }
            }
        }
    }

    private fun pickColor() {
        val colors = listOf(0xFFFF2A2A.toInt(), 0xFF35E07A.toInt(), 0xFF28E5FF.toInt(), 0xFFFFFFFF.toInt())
        val names = listOf("Red", "Green", "Cyan", "White")
        sheet.pick("Crosshair color", names.indices.map { Sheet.Item(names[it], dot = colors[it]) }) {
            overlay(OverlayService.CROSSHAIR, colors[it])
        }
    }

    private fun overlay(kind: String, color: Int = 0) {
        if (Settings.canDrawOverlays(context)) return OverlayService.start(activity, kind, color)
        if (!Shell.connected) {
            toast("Allow SPLASM to display over other apps, then tap the card again")
            activity.startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
            )
            return
        }
        worker.execute {
            booster.execute("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            booster.execute("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
            activity.runOnUiThread { OverlayService.start(activity, kind, color) }
        }
    }

    private fun keepRunning() {
        KeepAlive.set(context, true)
        OverlayService.start(activity, OverlayService.GUARD)
        if (Shell.connected) {
            worker.execute { KeepAlive.allow(context) }
        } else if (!context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)) {
            open(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
        }
        changed()
        val why = Exits.last(context)
        sheet.tell(
            "Keep SPLASM running",
            (if (why != null) "Last time it closed: $why.\n\n" else "") + KeepAlive.STEPS,
            listOf(
                "COPY REPORT" to {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("SPLASM report", Exits.report(context)))
                    toast("Report copied. Paste it in your chat.")
                },
                "APP SETTINGS" to { open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS) }
            )
        )
    }

    private fun open(action: String) {
        runCatching { activity.startActivity(Intent(action, Uri.parse("package:${context.packageName}"))) }
    }

    private fun askForShizuku() {
        toast("Connect Shizuku first")
        connect()
    }

    private fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
