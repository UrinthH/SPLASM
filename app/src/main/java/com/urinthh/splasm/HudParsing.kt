package com.urinthh.splasm

/* Readers for what the hardware monitor gets from Android. Plain Kotlin, so they can be tested. */

private val SPACES = Regex("\\s+")

/** Splits a script's output at its "@name" lines. */
fun sections(output: String): Map<String, String> {
    val parts = mutableMapOf<String, StringBuilder>()
    var current: StringBuilder? = null
    for (line in output.lineSequence()) {
        if (line.startsWith("@")) {
            current = StringBuilder().also { parts[line.drop(1)] = it }
        } else {
            current?.appendLine(line)
        }
    }
    return parts.mapValues { it.value.toString() }
}

/** Busy and total CPU time from the "cpu" line of /proc/stat. */
fun cpuTimes(line: String): Pair<Long, Long>? {
    val parts = line.trim().split(SPACES)
    if (parts.firstOrNull() != "cpu") return null
    val values = parts.drop(1).take(8).mapNotNull { it.toLongOrNull() }
    if (values.size < 5) return null
    val total = values.sum()
    return (total - values[3] - values[4]) to total
}

fun cpuPercent(before: Pair<Long, Long>, after: Pair<Long, Long>): Int? {
    val total = after.second - before.second
    if (total <= 0) return null
    return (100 * (after.first - before.first) / total).toInt().coerceIn(0, 100)
}

/** When each frame appeared, from "dumpsys SurfaceFlinger --latency": the middle column, in nanoseconds. */
fun presentTimes(dump: String): List<Long> =
    dump.lineSequence()
        .mapNotNull { line ->
            val parts = line.trim().split(SPACES)
            if (parts.size == 3) parts[1].toLongOrNull() else null
        }
        .filter { it > 0 && it != Long.MAX_VALUE }
        .toList()
        .sorted()

/** Frames per second over the last second of drawing, or zero when nothing was drawn lately. */
fun framesPerSecond(times: List<Long>, now: Long): Double {
    val latest = times.lastOrNull() ?: return 0.0
    if (now - latest > 1_000_000_000L) return 0.0
    val recent = times.filter { it > latest - 1_000_000_000L }
    if (recent.size < 2) return 0.0
    return (recent.size - 1) * 1e9 / (recent.last() - recent.first())
}

/** Milliseconds between frames newer than [after]. */
fun frameGaps(times: List<Long>, after: Long): List<Float> =
    times.zipWithNext()
        .filter { it.second > after && it.second - it.first < 1_000_000_000L }
        .map { (it.second - it.first) / 1e6f }

private val LAYER_APP = Regex("([A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+)/")
private val SCREEN_APP = Regex("\\su\\d+\\s+([A-Za-z0-9._]+)/")

/** The layer names in "dumpsys SurfaceFlinger --list", game-style screens first. */
fun layerNames(list: String): List<String> =
    list.lineSequence()
        .map { line ->
            val text = line.trim()
            if (text.startsWith("RequestedLayerState{")) {
                text.removePrefix("RequestedLayerState{").substringBefore(" parentId").removeSuffix("}")
            } else text
        }
        .filter { it.isNotEmpty() && '\'' !in it && !it.startsWith("Background for") && !it.startsWith("Bounds for") }
        .distinct()
        .toList()
        .sortedBy { if ("SurfaceView" in it && "BLAST" in it) 0 else if ("SurfaceView" in it) 1 else 2 }

fun layersOf(list: String, app: String): List<String> = layerNames(list).filter { "$app/" in it }

/**
 * The layers to measure for a game's FPS. A game that draws in a SurfaceView is only measured there:
 * its other layers can redraw at the screen's Hz, which is not the game's speed.
 */
fun gameLayers(list: String, app: String): List<String> {
    val all = layersOf(list, app)
    return all.filter { "SurfaceView" in it }.ifEmpty { all }
}

/** The package a layer belongs to, from its name. */
fun appOfLayer(layer: String): String? = LAYER_APP.find(layer)?.groupValues?.get(1)

/** Every other app's game-style screen, for when SPLASM could not tell which app is on screen. */
fun surfaceLayers(list: String, ignore: Set<String>): List<String> =
    layerNames(list).filter { name -> "SurfaceView" in name && appOfLayer(name).let { it != null && it !in ignore } }

/** Frames drawn so far by each layer, from "dumpsys SurfaceFlinger --timestats -dump". */
fun frameTotals(dump: String): Map<String, Long> {
    val totals = mutableMapOf<String, Long>()
    var layer: String? = null
    for (line in dump.lineSequence()) {
        val text = line.trim()
        if (text.startsWith("layerName")) {
            layer = text.substringAfter('=').trim()
        } else if (layer != null && text.startsWith("totalFrames")) {
            val frames = text.substringAfter('=').trim().toLongOrNull() ?: continue
            // a layer is listed once for each screen speed it ran at, so add them up
            totals[layer] = (totals[layer] ?: 0L) + frames
        }
    }
    return totals
}

/** Frames the game drew between two readings: the app's own screen first, else another game-style screen. */
fun framesDrawn(before: Map<String, Long>, after: Map<String, Long>, app: String?, ignore: Set<String>): Long {
    val drawn = after.mapValues { it.value - (before[it.key] ?: it.value) }.filterValues { it > 0 }
    val own = drawn.filterKeys { app != null && "$app/" in it }
    own.filterKeys { "SurfaceView" in it }.values.maxOrNull()?.let { return it }
    surfaceLayers(drawn.keys.joinToString("\n"), ignore).mapNotNull { drawn[it] }.maxOrNull()?.let { return it }
    // a game that has a SurfaceView is never measured on its other layers
    val hasSurface = after.keys.any { app != null && "$app/" in it && "SurfaceView" in it }
    return if (hasSurface) 0L else own.values.maxOrNull() ?: 0L
}

/** The app on screen: its resumed activity first, then the focused window. */
fun appOnScreen(lines: String, ignore: Set<String>): String? =
    lines.lineSequence()
        .sortedBy { if ("ResumedActivity" in it) 0 else 1 }
        .mapNotNull { SCREEN_APP.find(it)?.groupValues?.get(1) }
        .firstOrNull { it !in ignore }

/** A temperature from "dumpsys thermalservice". Type 0 is the CPU, 1 the graphics chip. */
fun thermalFromService(dump: String, type: Int): Float? =
    Regex("mValue=([0-9.]+), mType=$type,")
        .findAll(dump.substringAfter("Current temperatures from HAL").substringBefore("Current cooling"))
        .mapNotNull { it.groupValues[1].toFloatOrNull() }
        .filter { it > 0 && it < 150 }
        .maxOrNull()

/** The same from lines of "<zone name> <value>", for zones whose name contains [word]. */
fun thermalFromZones(lines: String, word: String): Float? =
    lines.lineSequence()
        .mapNotNull { line ->
            val parts = line.trim().split(SPACES)
            val raw = if (parts.size == 2 && word in parts[0].lowercase()) parts[1].toFloatOrNull() else null
            raw?.let { if (it > 1000) it / 1000 else it }
        }
        .filter { it > 0 && it < 150 }
        .maxOrNull()

/** Graphics load from a driver file, such as "45", "45 %" or "45@800000000". */
fun gpuPercent(text: String): Int? =
    Regex("^\\s*(\\d{1,3})\\b").find(text)?.groupValues?.get(1)?.toInt()?.takeIf { it <= 100 }
