package com.urinthh.splasm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks the tweaks against a pretend phone. */
class BoosterTest {

    private class Phone {
        val settings = mutableMapOf(
            "system/peak_refresh_rate" to "60.0",
            "global/zen_mode" to "0",
            "global/window_animation_scale" to "1.0",
            "global/transition_animation_scale" to "1.0",
            "global/animator_duration_scale" to "1.0"
        )
        val commands = mutableListOf<String>()
        var broken = false
        var undo = ""

        fun shell(command: String): ShellResult {
            commands.add(command)
            if (broken) return ShellResult(1, "")
            val word = command.split(" ")
            if (word[0] == "settings") {
                val key = "${word[2]}/${word[3]}"
                when (word[1]) {
                    "get" -> return ShellResult(0, settings[key] ?: "null")
                    "put" -> settings[key] = word[4]
                    "delete" -> settings.remove(key)
                }
            }
            if (command.startsWith("cmd notification set_dnd")) {
                settings["global/zen_mode"] = if (word.last() == "off") "0" else "1"
            }
            return ShellResult(0, "")
        }

        val booster = Booster(::shell, { undo }, { undo = it })
    }

    private fun request(enabled: Set<Tweak> = Tweak.values().toSet()) = BoostRequest(
        game = "com.game",
        apps = listOf("com.game", "com.chat", "com.keep", "bad;name"),
        keep = setOf("com.keep"),
        maxRefresh = 120,
        enabled = enabled
    )

    @Test
    fun restorePutsEverySettingBack() {
        val phone = Phone()
        val before = phone.settings.toMap()
        val report = phone.booster.boost(request())
        assertTrue(report.failed.isEmpty())
        assertEquals("120.0", phone.settings["system/min_refresh_rate"])
        assertTrue(phone.booster.restore())
        assertEquals(before, phone.settings)
        assertEquals("", phone.undo)
    }

    @Test
    fun boostingTwiceStillRestoresTheOriginals() {
        val phone = Phone()
        val before = phone.settings.toMap()
        phone.booster.boost(request())
        phone.booster.boost(request())
        phone.booster.restore()
        assertEquals(before, phone.settings)
    }

    @Test
    fun failedRestoreIsKeptAndTriedAgain() {
        val phone = Phone()
        val before = phone.settings.toMap()
        phone.booster.boost(request())
        phone.broken = true
        assertFalse(phone.booster.restore())
        phone.broken = false
        phone.booster.boost(request())
        assertTrue(phone.booster.restore())
        assertEquals(before, phone.settings)
    }

    @Test
    fun theGameAndProtectedAppsAreLeftAlone() {
        val phone = Phone()
        phone.booster.boost(request(setOf(Tweak.CLEAR, Tweak.DEEP)))
        assertEquals(listOf("cmd activity kill com.chat", "cmd activity force-stop com.chat"), phone.commands)
    }

    @Test
    fun doNotDisturbThatWasAlreadyOnStaysOn() {
        val phone = Phone()
        phone.settings["global/zen_mode"] = "2"
        phone.booster.boost(request(setOf(Tweak.DND)))
        phone.booster.restore()
        assertEquals("2", phone.settings["global/zen_mode"])
    }
}
