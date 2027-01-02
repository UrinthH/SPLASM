package com.urinthh.splasm

/** The whole phone's memory, in megabytes. */
data class PhoneMemory(val total: Long, val free: Long)

/** Reads /proc/meminfo. */
fun readMemory(meminfo: String): PhoneMemory? {
    fun value(name: String) = Regex("$name:\\s+(\\d+) kB").find(meminfo)?.groupValues?.get(1)?.toLong()
    val total = value("MemTotal") ?: return null
    val free = value("MemAvailable") ?: return null
    return PhoneMemory(total / 1024, free / 1024)
}

/** So little that Android will soon start closing apps. */
fun isLow(memory: PhoneMemory): Boolean = memory.free < maxOf(350L, memory.total * 14 / 100)

/**
 * Frees memory when it runs low while a game is on screen. Looking costs next to nothing; it only
 * acts when needed, and rests in between so the game does not stutter for nothing.
 */
class MemoryWatch(
    private val meminfo: () -> String,
    private val onScreen: () -> String?,
    private val freeUp: () -> Unit,
    private val settle: () -> Unit,
    private val now: () -> Long
) {
    /** How often it has freed memory, and how much it gained the last time, in megabytes. */
    var times = 0
        private set
    var gained = 0L
        private set
    private var next = 0L

    fun look(games: Set<String>) {
        val before = readMemory(meminfo()) ?: return
        if (!isLow(before) || now() < next) return
        if (onScreen() !in games) {
            next = now() + NO_GAME
            return
        }
        freeUp()
        settle()
        gained = ((readMemory(meminfo())?.free ?: before.free) - before.free).coerceAtLeast(0)
        times++
        // if there was little to close, trying again soon would only cost speed
        next = now() + if (gained < 50) REST_AFTER_LITTLE else REST
    }

    companion object {
        const val NO_GAME = 20_000L
        const val REST = 45_000L
        const val REST_AFTER_LITTLE = 180_000L
    }
}
