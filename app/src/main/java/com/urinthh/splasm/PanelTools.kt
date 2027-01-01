package com.urinthh.splasm

import kotlin.math.roundToInt

/* What the Game Panel does to the phone. Plain Kotlin, so it can be tested. */

/** The id the profile's changes are saved under, so RESET ALL puts them back too. */
const val PROFILE = "PROFILE"

enum class Profile(val title: String) { BATTERY("BATTERY"), BALANCE("BALANCE"), PERFORMANCE("PERFORMANCE") }

/** Switches profile through [booster] and says what really changed. Blocking. */
fun applyProfile(profile: Profile, booster: Booster, maxHertz: Int): List<String> {
    booster.reset(PROFILE)
    // a profile takes over from the cards that change the same things, so BALANCE really goes back
    if (profile != Profile.BALANCE) booster.reset(Tweak.REFRESH.name)
    if (profile == Profile.BATTERY) booster.reset(Tweak.FIXED.name)
    val done = mutableListOf<String>()

    fun refresh(hertz: Int) {
        val ok = listOf("peak_refresh_rate", "min_refresh_rate")
            .map { booster.setting(PROFILE, "system", it, "$hertz.0") }
            .all { it }
        done += if (ok) "$hertz Hz" else "screen speed unchanged"
    }

    fun saverOn() = booster.get("global", "low_power") == "1"

    fun saver(on: Boolean) {
        if (saverOn() == on) return
        booster.change(
            PROFILE, "power/saver",
            "cmd power set-mode ${if (on) 1 else 0}",
            "cmd power set-mode ${if (on) 0 else 1}"
        )
    }

    when (profile) {
        Profile.BALANCE -> done += "Your normal settings"
        Profile.BATTERY -> {
            refresh(60)
            saver(true)
            // Android refuses Battery Saver while charging
            done += if (saverOn()) "battery saver on" else "unplug to use battery saver"
        }
        Profile.PERFORMANCE -> {
            saver(false)
            refresh(maxHertz)
            val steady = booster.change(
                PROFILE, "power/fixed",
                "cmd power set-fixed-performance-mode-enabled true",
                "cmd power set-fixed-performance-mode-enabled false"
            )
            if (steady) done += "steady speed"
            if (booster.execute("cmd activity kill-all")) done += "background cleared"
        }
    }
    return done
}

/** The average time in milliseconds from the last lines of "ping", or nothing when no answer came. */
fun pingAverage(output: String): Int? =
    Regex("min/avg/max\\S* = [0-9.]+/([0-9.]+)/").find(output)?.groupValues?.get(1)?.toDoubleOrNull()?.roundToInt()
