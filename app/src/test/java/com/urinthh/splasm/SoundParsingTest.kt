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
        assertEquals(mapOf(1017 to false), playingSounds(dump, ownPid = 111))
    }

    @Test
    fun voiceChatIsToldApartFromGameSound() {
        // columns as Android 13 prints them: ... flags, format, channels, rate, stream type, usage, content
        val rows = """
           F  1     41    yes   4567    1017      88 A  0x000 00000001 00000003  48000  3   1  2   0.0
                    42    yes   4567    1025      89 A  0x000 00000001 00000001  16000  0   2  1   0.0
                    43    yes   4567    1033      90 A  0x600 00000001 00000003  48000  3   e  0   0.0
                    44    yes   4567    1041      91 A  0x000 00000001 00000001   8000  6   3  1   0.0
        """.trimIndent()
        assertEquals(mapOf(1017 to false, 1025 to true, 1033 to false, 1041 to true), playingSounds(rows, ownPid = 1))
    }

    @Test
    fun theReportKeepsTheOutputAndItsTracks() {
        val lines = soundLines(dump)
        assertEquals(7, lines.size)
        assertEquals(true, lines.none { "AudioIn" in it })
    }
}
