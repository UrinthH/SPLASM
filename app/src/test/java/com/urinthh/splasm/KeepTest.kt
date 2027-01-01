package com.urinthh.splasm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepTest {

    @Test
    fun aBrokenAppIsNotRestartedForever() {
        val revivals = Revivals(max = 3, window = 1000)
        repeat(3) { assertTrue(revivals.allow(it.toLong())) }
        assertFalse(revivals.allow(500))
        assertTrue(revivals.allow(1500))
    }

    @Test
    fun eachAppKeepsItsOwnDriver() {
        val (apps, values) = withDriver("com.a,com.b", "angle,native", "com.c", "native")
        assertEquals("com.a,com.b,com.c", apps)
        assertEquals("angle,native,native", values)
        assertEquals("angle", driverOf(apps, values, "com.a"))
        assertNull(driverOf(apps, values, "com.d"))
    }

    @Test
    fun changingAndRemovingOneApp() {
        assertEquals("com.b,com.a" to "native,angle", withDriver("com.a,com.b", "native,native", "com.a", "angle"))
        assertEquals("com.b" to "native", withDriver("com.a,com.b", "angle,native", "com.a", null))
        assertEquals("" to "", withDriver("null", "null", "com.a", null))
        assertEquals("com.a" to "angle", withDriver("null", "null", "com.a", "angle"))
    }
}
