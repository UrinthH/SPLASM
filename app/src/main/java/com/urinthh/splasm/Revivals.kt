package com.urinthh.splasm

/** Stops a broken SPLASM from being started over and over: at most [max] times in [window] milliseconds. */
class Revivals(private val max: Int = 6, private val window: Long = 600_000) {
    private val times = ArrayDeque<Long>()

    @Synchronized
    fun allow(now: Long): Boolean {
        while (times.isNotEmpty() && now - times.first() >= window) times.removeFirst()
        if (times.size >= max) return false
        times.addLast(now)
        return true
    }
}
