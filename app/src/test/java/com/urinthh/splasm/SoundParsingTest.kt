package com.urinthh.splasm

import org.junit.Assert.assertEquals
import org.junit.Test

/** Checks the sound reader against sample Android output. */
class SoundParsingTest {

    private val dump = """
        Output thread 0xb4, name AudioOut_D, tid 900, type 0 (MIXER):
          Standby: no
          2 Tracks of which 1 are active
            Type     Id Active Client Session Port Id S  Flags   Format
           F  1     41    yes   4567    1017      88 A  0x000 00000001
                    42     no   4567    1025      89 I  0x000 00000001
                    43    yes    111     777      90 A  0x000 00000001
        Input thread 0xb5, name AudioIn_E:
          Standby: no
    """.trimIndent()

    @Test
    fun onlyOtherAppsPlayingNowAreBoosted() {
        assertEquals(setOf(1017), playingSessions(dump, ownPid = 111))
    }

    @Test
    fun theReportKeepsTheOutputAndItsTracks() {
        val lines = soundLines(dump)
        assertEquals(7, lines.size)
        assertEquals(true, lines.none { "AudioIn" in it })
    }
}
