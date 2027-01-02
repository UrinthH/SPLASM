package com.urinthh.splasm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryWatchTest {

    private var free = 300L
    private var front: String? = "game"
    private var clock = 1_000L
    private var swept = 0
    private var gain = 200L

    private fun info() = "MemTotal:        2851840 kB\nMemFree:  1000 kB\nMemAvailable:    ${free * 1024} kB\n"

    private val watch = MemoryWatch(
        meminfo = ::info,
        onScreen = { front },
        freeUp = {
            swept++
            free += gain
        },
        settle = {},
        now = { clock }
    )

    private fun look(later: Long = 0) {
        clock += later
        watch.look(setOf("game"))
    }

    @Test
    fun readsMemory() {
        assertEquals(PhoneMemory(2785, 300), readMemory(info()))
        assertNull(readMemory("nothing here"))
        assertTrue(isLow(PhoneMemory(2785, 300)))
        assertFalse(isLow(PhoneMemory(2785, 600)))
    }

    @Test
    fun actsOnlyWhenLowInAGame() {
        free = 900
        look()
        assertEquals(0, swept)

        free = 300
        front = "browser"
        look()
        assertEquals(0, swept)

        front = "game"
        look(MemoryWatch.NO_GAME)
        assertEquals(1, swept)
        assertEquals(200, watch.gained)
    }

    @Test
    fun restsInBetween() {
        look()
        free = 300
        look(MemoryWatch.REST - 1)
        assertEquals(1, swept)
        gain = 10
        look(1)
        assertEquals(2, swept)
        // little was gained, so it waits longer
        free = 300
        look(MemoryWatch.REST)
        assertEquals(2, swept)
        look(MemoryWatch.REST_AFTER_LITTLE)
        assertEquals(3, swept)
        assertEquals(3, watch.times)
    }
}
