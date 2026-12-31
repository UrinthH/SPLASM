package com.urinthh.splasm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks the tweaks against a pretend phone. */
class BoosterTest {

    private class Phone {
        val settings = mutableMapOf("global/scale" to "1.0", "system/rate" to "60.0")
        val commands = mutableListOf<String>()
        var broken = false
        var saved = ""

        fun shell(command: String): ShellResult {
            commands.add(command)
            if (broken) return ShellResult(1, "")
            if (command.startsWith("unsupported")) return ShellResult(0, "performance not supported by this app")
            val word = command.split(" ")
            if (word[0] == "settings") {
                val key = "${word[2]}/${word[3]}"
                when (word[1]) {
                    "get" -> return ShellResult(0, (settings[key] ?: "null") + "\n")
                    "put" -> settings[key] = word[4]
                    "delete" -> settings.remove(key)
                }
            }
            return ShellResult(0, "")
        }

        val booster = Booster(::shell, { saved }, { saved = it })
    }

    @Test
    fun resetPutsEverySettingBack() {
        val phone = Phone()
        val before = phone.settings.toMap()
        assertTrue(phone.booster.setting("a", "global", "scale", "0.5"))
        assertTrue(phone.booster.setting("b", "global", "missing", "1"))
        assertEquals("0.5", phone.settings["global/scale"])
        assertEquals(setOf("a", "b"), phone.booster.active())
        assertTrue(phone.booster.reset())
        assertEquals(before, phone.settings)
        assertTrue(phone.booster.active().isEmpty())
    }

    @Test
    fun applyingTwiceKeepsTheOriginal() {
        val phone = Phone()
        phone.booster.setting("a", "system", "rate", "90.0")
        phone.booster.setting("a", "system", "rate", "120.0")
        phone.booster.reset("a")
        assertEquals("60.0", phone.settings["system/rate"])
    }

    @Test
    fun resetOneTweakLeavesTheOthers() {
        val phone = Phone()
        phone.booster.setting("a", "global", "scale", "0.5")
        phone.booster.setting("b", "system", "rate", "90.0")
        phone.booster.reset("a")
        assertEquals("1.0", phone.settings["global/scale"])
        assertEquals("90.0", phone.settings["system/rate"])
        assertEquals(setOf("b"), phone.booster.active())
    }

    @Test
    fun failedChangeIsNotShownAsActive() {
        val phone = Phone()
        assertFalse(phone.booster.change("a", "mode", "unsupported mode", "undo mode"))
        assertTrue(phone.booster.active().isEmpty())
    }

    @Test
    fun failedResetIsKeptForLater() {
        val phone = Phone()
        phone.booster.setting("a", "global", "scale", "0.5")
        phone.broken = true
        assertFalse(phone.booster.reset())
        phone.broken = false
        assertTrue(phone.booster.reset())
        assertEquals("1.0", phone.settings["global/scale"])
    }

    @Test
    fun strangeValuesAreNotTouched() {
        val phone = Phone()
        phone.settings["global/odd"] = "a;b"
        assertFalse(phone.booster.setting("a", "global", "odd", "1"))
        assertEquals("a;b", phone.settings["global/odd"])
    }

    @Test
    fun memoryUseAddsUpEveryProcessOfAnApp() {
        val ps = "  RSS NAME\n 2048 com.game\n 1024 com.game:voice\n 9000 system_server\n 5120 com.chat\n"
        assertEquals(listOf("com.chat" to 5L, "com.game" to 3L), memoryUse(ps, setOf("com.game", "com.chat")))
    }
}
