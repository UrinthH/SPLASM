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
        assertEquals(220 * 1.75, pitchOf(changed(Voice.CHIPMUNK, tone(220.0))), 20.0)
        assertEquals(220 * 1.33, pitchOf(changed(Voice.HIGH, tone(220.0))), 8.0)
        assertEquals(220 * 1.52, pitchOf(changed(Voice.HIGHER, tone(220.0))), 8.0)
    }

    /** How much of the sound sits on the harmonics of [base]. Wobble and crackle fall between them. */
    private fun clean(samples: ShortArray, base: Double): Double {
        val from = samples.size / 4
        val count = samples.size - from
        val onPitch = (1..8).sumOf { k ->
            var re = 0.0
            var im = 0.0
            for (i in from until samples.size) {
                val a = 2 * PI * base * k * i / rate
                re += samples[i] * cos(a)
                im += samples[i] * sin(a)
            }
            (re * re + im * im) * 2 / count
        }
        return onPitch / (from until samples.size).sumOf { samples[it].toDouble() * samples[it] }
    }

    @Test
    fun theHighVoicesStayClean() {
        // something like a voice: one pitch and its overtones
        for (base in listOf(110.0, 150.0, 220.0)) {
            val plain = ShortArray(rate) { i ->
                ((1..8).sumOf { k -> 0.3 / k * sin(2 * PI * base * k * i / rate + k) } * 32767).toInt().toShort()
            }
            for ((voice, ratio) in listOf(Voice.HIGH to 1.33, Voice.HIGHER to 1.52)) {
                val share = clean(changed(voice, plain), base * ratio)
                assertTrue("$voice at $base is only $share clean", share > 0.85)
            }
        }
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
        assertEquals(VoiceState(Voice.ROBOT, 2, "live"), readVoiceState("${Voice.ROBOT.ordinal}|2|live"))
        assertNull(readVoiceState(""))
        assertNull(readVoiceState("99|1|live"))
        assertEquals("Your game is getting the Robot voice.", voiceWords(VoiceState(Voice.ROBOT, 1, "live")))
    }
}
