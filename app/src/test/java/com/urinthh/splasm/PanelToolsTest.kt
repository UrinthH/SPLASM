package com.urinthh.splasm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelToolsTest {

    /** A pretend phone: "settings" and "cmd power" change these values. */
    private class Phone {
        val settings = mutableMapOf("system/peak_refresh_rate" to "90.0", "global/low_power" to "0")
        val commands = mutableListOf<String>()
        var undo = ""
        var charging = false
        val booster = Booster(::exec, { undo }, { undo = it })

        private fun exec(command: String): ShellResult {
            commands += command
            val word = command.split(' ')
            when {
                command.startsWith("settings get ") ->
                    return ShellResult(0, settings["${word[2]}/${word[3]}"] ?: "null")
                command.startsWith("settings put ") -> settings["${word[2]}/${word[3]}"] = word[4]
                command.startsWith("settings delete ") -> settings.remove("${word[2]}/${word[3]}")
                command.startsWith("cmd power set-mode ") ->
                    if (!charging) settings["global/low_power"] = word[3]
            }
            return ShellResult(0, "")
        }
    }

    @Test
    fun batteryLowersTheScreenAndBalancePutsItBack() {
        val phone = Phone()
        val done = applyProfile(Profile.BATTERY, phone.booster, 90)
        assertEquals(listOf("60 Hz", "battery saver on"), done)
        assertEquals("60.0", phone.settings["system/peak_refresh_rate"])
        assertEquals("60.0", phone.settings["system/min_refresh_rate"])

        applyProfile(Profile.BALANCE, phone.booster, 90)
        assertEquals("90.0", phone.settings["system/peak_refresh_rate"])
        assertNull(phone.settings["system/min_refresh_rate"])
        assertEquals("0", phone.settings["global/low_power"])
        assertTrue(phone.booster.active().isEmpty())
    }

    @Test
    fun saysWhenChargingStopsBatterySaver() {
        val phone = Phone().apply { charging = true }
        assertTrue("unplug to use battery saver" in applyProfile(Profile.BATTERY, phone.booster, 90))
    }

    @Test
    fun performanceUsesTheFastestScreenAndClearsTheBackground() {
        val phone = Phone()
        val done = applyProfile(Profile.PERFORMANCE, phone.booster, 90)
        assertEquals(listOf("90 Hz", "steady speed", "background cleared"), done)
        assertTrue("cmd activity kill-all" in phone.commands)
        assertTrue(PROFILE in phone.booster.active())

        phone.booster.reset()
        assertTrue("cmd power set-fixed-performance-mode-enabled false" in phone.commands)
        assertFalse(PROFILE in phone.booster.active())
    }

    @Test
    fun aProfileTakesOverFromTheRefreshCard() {
        val phone = Phone()
        phone.booster.setting(Tweak.REFRESH.name, "system", "peak_refresh_rate", "75.0")
        applyProfile(Profile.BATTERY, phone.booster, 90)
        applyProfile(Profile.BALANCE, phone.booster, 90)
        assertEquals("90.0", phone.settings["system/peak_refresh_rate"])
        assertTrue(phone.booster.active().isEmpty())
    }

    @Test
    fun readsTheAveragePing() {
        val output = "4 packets transmitted, 4 received\nrtt min/avg/max/mdev = 31.2/38.6/52.0/7.1 ms\n"
        assertEquals(39, pingAverage(output))
        assertNull(pingAverage("4 packets transmitted, 0 received, 100% packet loss"))
    }
}
