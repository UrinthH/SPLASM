package com.urinthh.splasm

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** One line of the monitor. */
data class HudRow(
    val label: String,
    val color: Int,
    val value: String,
    val unit: String,
    val value2: String = "",
    val unit2: String = "",
    val white: Boolean = false
)

/** [source] says how the frames are counted, so a screenshot shows what is going on. */
data class HudData(val rows: List<HudRow>, val frametime: Float?, val graph: List<Float>, val source: String = "")

/** Collects the numbers once a second. Frames, CPU load and most temperatures need Shizuku. */
class HudReader(private val context: Context) {

    private var app: String? = null
    private var layer: String? = null
    private var searchIn = 0
    private var quiet = 0
    private var lastFrame = 0L
    private var fpsSum = 0.0
    private var fpsCount = 0
    private var cpuBefore: Pair<Long, Long>? = null
    private var tick = 0
    private var cpuHeat: Float? = null
    private var gpuHeat: Float? = null
    private var appMemory: Long? = null
    private var statsOn = false
    private var framesBefore: Pair<Map<String, Long>, Long>? = null
    private val ignored = setOf(context.packageName, "com.android.systemui")
    private var screen = ""
    private var lastFps = 0.0
    private var missed = 0
    private val gaps = ArrayDeque<Float>()

    /** Blocking. */
    fun read(): HudData {
        val connected = Shell.connected
        // these questions make Android work hard and can make a game stutter, so ask them rarely
        val slow = tick % 5 == 0
        val look = lastFps <= 0 && tick % 3 == 0
        tick++
        val found = if (connected) sections(Shell.exec(script(slow, look)).output) else emptyMap()

        found["focus"]?.let { lines ->
            screen = lines
            // keep measuring the same game for as long as it is still drawing
            if (lastFps <= 0) appOnScreen(lines, ignored)?.let { if (it != app) switchTo(it) }
        }
        if (slow) {
            val service = found["thermal"].orEmpty()
            val zones = found["zones"].orEmpty()
            cpuHeat = thermalFromService(service, 0) ?: thermalFromZones(zones, "cpu") ?: thermalFromZones(zones, "soc")
            gpuHeat = thermalFromService(service, 1) ?: thermalFromZones(zones, "gpu")
            appMemory = app?.let { name -> memoryUse(found["ps"].orEmpty(), setOf(name)).firstOrNull()?.second }
        }

        var load: Int? = null
        found["stat"]?.let { cpuTimes(it) }?.let { now ->
            cpuBefore?.let { load = cpuPercent(it, now) }
            cpuBefore = now
        }
        val fps = if (connected) measureFrames(found["frames"]) else 0.0
        lastFps = fps
        if (fps > 0) {
            fpsSum += fps
            fpsCount++
            missed = 0
            forgetReport(context)
        } else if (connected && !MainActivity.visible && ++missed % 10 == 5) {
            keepReport()
        }
        val source = when {
            !connected -> "needs Shizuku"
            layer != null -> "screen"
            fps > 0 -> "counter"
            else -> "no data"
        }
        val frametime = if (fps > 0) (1000 / fps).toFloat() else null
        return HudData(rows(connected, found["gpu"], load, fps), frametime, gaps.toList(), source)
    }

    fun close() {
        if (statsOn) Shell.exec("dumpsys SurfaceFlinger --timestats -disable -clear")
        statsOn = false
    }

    private fun script(slow: Boolean, look: Boolean): String {
        val lines = mutableListOf(
            "echo @stat; head -n1 /proc/stat",
            "echo @gpu; for f in $GPU_FILES; do [ -r \"\$f\" ] && head -n1 \"\$f\" && break; done"
        )
        layer?.let { lines.add("echo @frames; dumpsys SurfaceFlinger --latency '$it'") }
        if (look) {
            lines.add(
                "echo @focus; dumpsys activity activities | grep ResumedActivity; " +
                    "dumpsys window | grep mCurrentFocus"
            )
        }
        if (slow) {
            lines.add("echo @thermal; dumpsys thermalservice")
            lines.add(
                "echo @zones; for z in /sys/class/thermal/thermal_zone*; do " +
                    "echo \"\$(cat \$z/type 2>/dev/null) \$(cat \$z/temp 2>/dev/null)\"; done"
            )
            lines.add("echo @ps; ps -A -o RSS,NAME")
        }
        return lines.joinToString("\n")
    }

    private fun switchTo(name: String) {
        app = name
        layer = null
        searchIn = 0
        quiet = 0
        lastFrame = 0
        fpsSum = 0.0
        fpsCount = 0
        framesBefore = null
        appMemory = null
        gaps.clear()
    }

    private fun measureFrames(dump: String?): Double {
        val times = if (layer != null) presentTimes(dump.orEmpty()) else emptyList()
        val fps = framesPerSecond(times, System.nanoTime())
        quiet = if (fps > 0 || layer == null) 0 else quiet + 1
        // look for the game's screen again now and then: games change it between lobby and match
        if (searchIn-- <= 0 || quiet >= 3) {
            val found = findLayer()
            if (found != layer) lastFrame = 0
            layer = found
            searchIn = if (layer == null) 4 else 10
            if (layer != null) framesBefore = null
            quiet = 0
        }
        if (layer == null) return countFrames()
        frameGaps(times, lastFrame).forEach { addGap(it) }
        lastFrame = times.lastOrNull() ?: lastFrame
        return fps
    }

    /** The game's screen that is drawing right now. Takes over the app name if SPLASM had the wrong one. */
    private fun findLayer(): String? {
        val list = Shell.exec("dumpsys SurfaceFlinger --list").output
        app?.let { name -> drawing(gameLayers(list, name)) }?.let { return it }
        val other = drawing(surfaceLayers(list, ignored)) ?: return null
        appOfLayer(other)?.let { if (it != app) switchTo(it) }
        return other
    }

    private fun drawing(layers: List<String>): String? =
        layers.take(6)
            .map { it to (presentTimes(latency(it).output).lastOrNull() ?: 0L) }
            .filter { System.nanoTime() - it.second < 1_500_000_000L }
            .maxByOrNull { it.second }?.first

    private fun latency(name: String) = Shell.exec("dumpsys SurfaceFlinger --latency '$name'")

    private fun timestats(): ShellResult {
        if (!statsOn) {
            Shell.exec("dumpsys SurfaceFlinger --timestats -clear -enable")
            statsOn = true
        }
        return Shell.exec("dumpsys SurfaceFlinger --timestats -dump")
    }

    /** The second way, for phones that give no frame times: count the frames since last second. */
    private fun countFrames(): Double {
        val totals = frameTotals(timestats().output)
        val now = System.nanoTime()
        val before = framesBefore
        framesBefore = totals to now
        if (before == null) return 0.0
        val frames = framesDrawn(before.first, totals, app, ignored)
        if (frames <= 0) return 0.0
        val fps = frames * 1e9 / (now - before.second)
        addGap((1000 / fps).toFloat())
        return fps
    }

    /** Keeps what Android answered while a game showed no FPS, so it can be copied and looked at. */
    private fun keepReport() {
        val list = Shell.exec("dumpsys SurfaceFlinger --list")
        val names = layerNames(list.output)
        val game = app?.let { name ->
            runCatching { GameFinder.isGame(context.packageManager.getApplicationInfo(name, 0)) }.getOrNull()
        } == true
        if (!game && surfaceLayers(list.output, ignored).isEmpty()) return
        val shown = names.filter { name -> "SurfaceView" in name || app?.let { "$it/" in name } == true }
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
        val text = buildString {
            appendLine("SPLASM ${version.getOrNull()} | ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE}")
            appendLine("app=$app")
            appendLine("[screen]")
            screen.lineSequence().filter { it.isNotBlank() }.take(6).forEach { appendLine(it.trim().take(160)) }
            appendLine("[layers] code=${list.code} total=${names.size}")
            shown.ifEmpty { names }.take(20).forEach { appendLine(it.take(160)) }
            appendLine("[latency]")
            shown.take(5).forEach { name ->
                val answer = latency(name)
                val times = presentTimes(answer.output)
                val age = times.lastOrNull()?.let { (System.nanoTime() - it) / 1_000_000 }
                val first = answer.output.lineSequence().first().take(40)
                appendLine("code=${answer.code} frames=${times.size} age=${age}ms first=$first | ${name.take(90)}")
            }
            val stats = timestats()
            val totals = frameTotals(stats.output)
            appendLine("[timestats] code=${stats.code} chars=${stats.output.length} layers=${totals.size}")
            totals.entries.take(12).forEach { appendLine("${it.value} ${it.key.take(120)}") }
            if (totals.isEmpty()) stats.output.lineSequence().take(8).forEach { appendLine(it.take(120)) }
        }
        reports(context).edit().putString("report", text).apply()
    }

    private fun addGap(milliseconds: Float) {
        gaps.addLast(milliseconds)
        while (gaps.size > GRAPH_POINTS) gaps.removeFirst()
    }

    private fun rows(connected: Boolean, gpu: String?, load: Int?, fps: Double): List<HudRow> {
        val rows = mutableListOf<HudRow>()
        gpu?.let { gpuPercent(it) }?.let { rows.add(HudRow("GPU", GREEN, "$it", "%")) }
        gpuHeat?.let { rows.add(HudRow("GPU Temp", GREEN, "${it.roundToInt()}", "°C")) }
        load?.let { rows.add(HudRow("CPU Overall", BLUE, "$it", "%")) }
        val heat = cpuHeat?.roundToInt()
        val clock = cpuClock()
        if (heat != null && clock != null) {
            rows.add(HudRow("CPU Temp/Clock", BLUE, "$heat", "°C", "$clock", "MHz"))
        } else if (heat != null) {
            rows.add(HudRow("CPU Temp", BLUE, "$heat", "°C"))
        } else if (clock != null) {
            rows.add(HudRow("CPU Clock", BLUE, "$clock", "MHz"))
        }

        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        rows.add(HudRow("RAM", BLUE, "${(memory.totalMem - memory.availMem) / 1048576}", "MB"))
        appMemory?.let { rows.add(HudRow("RAM Usage/Process", BLUE, "$it", "MB")) }

        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
        val warmth = (battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10
        rows.add(HudRow("Battery", GREEN, "$warmth", "°C", "$level", "%"))
        watts(battery)?.let { rows.add(HudRow("Power", GREEN, String.format(Locale.US, "%.1f", it), "W")) }

        if (connected) {
            val now = if (fps > 0) "${fps.roundToInt()}" else "--"
            val average = if (fpsCount > 0) "${(fpsSum / fpsCount).roundToInt()}" else "--"
            rows.add(HudRow("Game FPS", PINK, now, "FPS", white = true))
            rows.add(HudRow("Game FPS Avg", PINK, average, "FPS", white = true))
        } else {
            rows.add(HudRow("Game FPS", PINK, "--", "Shizuku", white = true))
        }
        return rows
    }

    /** The fastest core right now, in MHz. */
    private fun cpuClock(): Long? =
        (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { core ->
            runCatching {
                File("/sys/devices/system/cpu/cpu$core/cpufreq/scaling_cur_freq").readText().trim().toLong() / 1000
            }.getOrNull()
        }.maxOrNull()

    /** Power the whole phone takes from the battery. Unknown while charging. */
    private fun watts(battery: Intent?): Double? {
        if (battery == null || battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) return null
        val raw = context.getSystemService(BatteryManager::class.java)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        if (raw == Int.MIN_VALUE) return null
        var current = abs(raw.toLong())
        if (current in 1..19_999) current *= 1000 // some phones report milliamps
        val watts = current * battery.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) / 1e9
        return watts.takeIf { it > 0.1 && it < 30 }
    }

    companion object {
        const val GRAPH_POINTS = 120

        private fun reports(context: Context) = context.getSharedPreferences("hud", Context.MODE_PRIVATE)

        /** What was saved while a game showed no FPS, or null. */
        fun savedReport(context: Context): String? = reports(context).getString("report", null)

        fun forgetReport(context: Context) {
            if (reports(context).contains("report")) reports(context).edit().remove("report").apply()
        }

        private const val GREEN = 0xFF2FD67C.toInt()
        private const val BLUE = 0xFF2E9BFF.toInt()
        private const val PINK = 0xFFE8709C.toInt()
        private const val GPU_FILES = "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage " +
            "/sys/kernel/ged/hal/gpu_utilization /sys/class/misc/mali0/device/utilization " +
            "/sys/class/misc/mali0/device/utilisation /sys/kernel/gpu/gpu_busy /sys/class/devfreq/*gpu*/load"
    }
}
