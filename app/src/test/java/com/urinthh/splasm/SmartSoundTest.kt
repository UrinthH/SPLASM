package com.urinthh.splasm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartSoundTest {

    private val footstep = -45f
    private val gunshot = 0f

    @Test
    fun footstepsGetTheWholeLift() {
        val middle = smartBands(20)[1]
        assertEquals(footstep + 20, middle.out(footstep), 0.01f)
    }

    @Test
    fun gunshotsAreHeldUnderFullVolume() {
        for (level in 1..VolumeBoost.VOICE_MAX) {
            for (band in smartBands(level)) assertEquals(-3f, band.out(gunshot), 0.01f)
        }
    }

    @Test
    fun lowRumbleIsLiftedLess() {
        val (low, middle) = smartBands(20)
        assertTrue(low.out(footstep) < middle.out(footstep))
    }

    @Test
    fun louderInIsNeverQuieterOut() {
        for (band in smartBands(20)) {
            val out = (-60..0).map { band.out(it.toFloat()) }
            assertEquals(out.sorted(), out)
        }
    }
}
