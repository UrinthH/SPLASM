package com.urinthh.splasm

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceEffectsTest {

    private val rate = 48000

    private fun tone(hz: Double) =
        ShortArray(rate) { (sin(2 * PI * hz * it / rate) * 0.5 * 32767).toInt().toShort() }

    private fun loudness(samples: ShortArray) = sqrt(samples.sumOf { it.toDouble() * it } / samples.size)

    /** The strongest pitch between 80 and 600 Hz, after the start. */
    private fun pitchOf(samples: ShortArray): Double = (80..600 step 2).maxByOrNull { hz ->
        var re = 0.0
        var im = 0.0
        for (i in samples.size / 4 until samples.size) {
            val a = 2 * PI * hz * i / rate
            re += samples[i] * cos(a)
            im += samples[i] * sin(a)
        }
        re * re + im * im
    }!!.toDouble()

    private fun changed(voice: Voice, samples: ShortArray) = samples.copyOf().also { VoiceEffect(voice, rate).process(it) }

    @Test
    fun deepIsLowerAndChipmunkIsHigher() {
        assertEquals(220 * 0.76, pitchOf(changed(Voice.DEEP, tone(220.0))), 16.0)
        assertEquals(220 * 0.6, pitchOf(changed(Voice.MONSTER, tone(220.0))), 16.0)
        assertEquals(220 * 1.65, pitchOf(changed(Voice.CHIPMUNK, tone(220.0))), 30.0)
    }

    @Test
    fun everyVoiceIsHeardAndSoundsDifferent() {
        val plain = tone(700.0)
        for (voice in Voice.values()) {
            val out = changed(voice, plain)
            val strength = loudness(out) / loudness(plain)
            assertTrue("$voice is $strength as loud", strength > 0.2 && strength < 3.0)
            assertTrue("$voice changed nothing", !out.contentEquals(plain))
        }
    }

    @Test
    fun silenceStaysSilent() {
        for (voice in Voice.values()) assertArrayEquals(ShortArray(4800), changed(voice, ShortArray(4800)))
    }

    @Test
    fun piecesSoundTheSameAsOneGo() {
        val plain = tone(300.0)
        for (voice in Voice.values()) {
            val effect = VoiceEffect(voice, rate)
            val pieces = plain.toList().chunked(480).flatMap { piece ->
                piece.toShortArray().also { effect.process(it) }.toList()
            }.toShortArray()
            assertArrayEquals(voice.name, changed(voice, plain), pieces)
        }
    }

    @Test
    fun explainsTheTestRecording() {
        assertEquals("Playing it. Tap other voices to compare.", testWords("ok|9000"))
        assertEquals("Very quiet. Speak closer and TEST again.", testWords("ok|40"))
        assertEquals("The phone gave SPLASM silence. Tap REPORT.", testWords("ok|0"))
        assertEquals("Shizuku stopped.", testWords("failed|Shizuku stopped."))
    }

    @Test
    fun readsWhatShizukuSays() {
        assertEquals(VoiceState(Voice.ROBOT, 2, "live"), readVoiceState("3|2|live"))
        assertNull(readVoiceState(""))
        assertNull(readVoiceState("99|1|live"))
        assertEquals("Your game is getting the Robot voice.", voiceWords(VoiceState(Voice.ROBOT, 1, "live")))
    }
}
