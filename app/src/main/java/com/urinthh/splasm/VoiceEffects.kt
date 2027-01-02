package com.urinthh.splasm

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** SPLASM's own voices, made by changing pitch and tone. None of them copies a real person. */
enum class Voice(val title: String) {
    HIGH("High"), HIGHER("Higher"), DEEP("Deep"), MONSTER("Monster"), CHIPMUNK("Chipmunk"), ROBOT("Robot"),
    ALIEN("Alien"), RADIO("Radio"), CAVE("Cave"), ANNOUNCER("Announcer")
}

/** What the voice changer in Shizuku says it is doing. */
data class VoiceState(val voice: Voice, val method: Int, val status: String)

/** Reads "voice|method|status". Null while the voice changer is off. */
fun readVoiceState(text: String): VoiceState? {
    val parts = text.split('|')
    val voice = parts.getOrNull(0)?.toIntOrNull()?.let { Voice.values().getOrNull(it) } ?: return null
    return VoiceState(voice, parts.getOrNull(1)?.toIntOrNull() ?: return null, parts.getOrNull(2).orEmpty())
}

/** The same in plain words. */
fun voiceWords(state: VoiceState): String = when (state.status) {
    "live" -> "Your game is getting the ${state.voice.title} voice."
    "direct" -> "Turn the game's mic off and on again."
    "unsure" -> "The game's mic is on. Ask a friend what they hear."
    "muted" -> "The phone is muting SPLASM's mic. Tap REPORT."
    else -> "ON. Now open your game and turn on its mic."
}

/** What to say after the Test button, from "ok|loudest" or "failed|why". */
fun testWords(answer: String): String {
    val loudest = answer.removePrefix("ok|").toIntOrNull()
    return when {
        !answer.startsWith("ok|") || loudest == null -> answer.substringAfter('|')
        loudest == 0 -> "The phone gave SPLASM silence. Tap REPORT."
        loudest < 600 -> "Very quiet. Speak closer and TEST again."
        else -> "Playing it. Tap other voices to compare."
    }
}

/**
 * Changes a voice one small piece at a time. It remembers what came before,
 * so use one for each stream of sound.
 */
class VoiceEffect(val voice: Voice, rate: Int) {

    private val stages: Array<Stage> = when (voice) {
        // only the pitch changes, and rumble is taken off, so these stay clear
        Voice.HIGH -> arrayOf(Tone(100.0, true, rate), Pitch(1.33f, rate), Gain(1.3f), Limit())
        Voice.HIGHER -> arrayOf(Tone(100.0, true, rate), Pitch(1.52f, rate), Gain(1.3f), Limit())
        Voice.DEEP -> arrayOf(Pitch(0.76f, rate), Gain(1.15f))
        Voice.MONSTER -> arrayOf(Pitch(0.6f, rate), Wobble(28.0, 0.4f, rate), Drive(2.2f))
        Voice.CHIPMUNK -> arrayOf(Pitch(1.75f, rate), Limit())
        Voice.ROBOT -> arrayOf(Ring(55.0, 0.85f, rate), Echo(7f, 0.55f, 0.55f, rate))
        Voice.ALIEN -> arrayOf(Pitch(1.25f, rate), Ring(230.0, 0.55f, rate), Gain(1.2f))
        Voice.RADIO -> arrayOf(Tone(450.0, true, rate), Tone(2600.0, false, rate), Drive(4f))
        Voice.CAVE -> arrayOf(Echo(150f, 0.45f, 0.6f, rate))
        Voice.ANNOUNCER -> arrayOf(Pitch(0.87f, rate), Drive(2.4f), Echo(60f, 0.2f, 0.25f, rate))
    }

    /** Changes the first [count] samples where they are. */
    fun process(samples: ShortArray, count: Int = samples.size) {
        for (i in 0 until count) {
            var x = samples[i] / 32768f
            for (stage in stages) x = stage.next(x)
            samples[i] = (x.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        }
    }

    private abstract class Stage {
        abstract fun next(x: Float): Float
    }

    private class Gain(private val by: Float) : Stage() {
        override fun next(x: Float) = x * by
    }

    /** Warm overdrive: louder quiet parts, soft tops. */
    private class Drive(private val by: Float) : Stage() {
        private val top = tanh(by)
        override fun next(x: Float) = tanh(x * by) / top
    }

    /**
     * Higher or lower, without changing how fast you talk. A reader runs through the last few
     * milliseconds at another speed. Before it runs out, it jumps by a whole wave of your voice, to
     * the place that sounds most the same, so the voice stays clean with no wobble.
     */
    private class Pitch(private val ratio: Float, rate: Int) : Stage() {
        private val past = FloatArray(8192)
        private val fade = rate * 256 / 48000
        private val shortest = maxOf(rate / 400, ((ratio - 1) * fade).toInt() + rate / 1000)
        private val longest = rate * 15 / 1000
        private val compare = rate / 100

        // how close to now, and how far back, the reader may get
        private val near = maxOf(ratio - 1, 0f) * fade + 4
        private val far = (longest + 64).toFloat()
        private var at = 0
        private var behind = near + if (ratio > 1) longest / 2 else 0
        private var before = 0f
        private var fading = 0

        override fun next(x: Float): Float {
            past[at] = x
            behind += 1 - ratio
            if (fading > 0) before += 1 - ratio
            else if (ratio > 1 && behind < near) jump(1)
            else if (ratio < 1 && behind > far) jump(-1)
            var y = read(behind)
            if (fading > 0) {
                val old = fading.toFloat() / fade
                y = y * (1 - old) + read(before) * old
                fading--
            }
            at = (at + 1) and 8191
            return y
        }

        /** [way] is 1 to go further back, -1 to come nearer. */
        private fun jump(way: Int) {
            before = behind
            behind += way * same(way)
            fading = fade
        }

        /** How far away the sound is most like what is being read now. */
        private fun same(way: Int): Int {
            val here = at - behind.toInt() - 1 + 8192
            var best = shortest
            var score = -Float.MAX_VALUE
            var away = shortest
            while (away <= longest) {
                var match = 0f
                var power = 1e-9f
                var k = 0
                while (k < compare) {
                    val b = past[(here - way * away - k) and 8191]
                    match += past[(here - k) and 8191] * b
                    power += b * b
                    k += 2
                }
                val found = match / sqrt(power)
                if (found > score) {
                    score = found
                    best = away
                }
                away += 2
            }
            return best
        }

        private fun read(behind: Float): Float {
            val place = at - behind - 1 + 8192
            val i = place.toInt()
            val part = place - i
            return past[i and 8191] * (1 - part) + past[(i + 1) and 8191] * part
        }
    }

    /** Rounds off the tops of loud shouts, so they do not crackle. Normal talking is untouched. */
    private class Limit : Stage() {
        override fun next(x: Float): Float {
            val size = abs(x)
            return if (size < 0.8f) x else sign(x) * (0.8f + 0.2f * tanh((size - 0.8f) / 0.2f))
        }
    }

    private open class Wave(hz: Double, rate: Int) {
        private val step = 2 * PI * hz / rate
        private var angle = 0.0

        fun value(): Float {
            angle += step
            if (angle > 2 * PI) angle -= 2 * PI
            return sin(angle).toFloat()
        }
    }

    /** The metal sound: the voice multiplied by a tone. */
    private class Ring(hz: Double, private val mix: Float, rate: Int) : Stage() {
        private val wave = Wave(hz, rate)
        override fun next(x: Float) = x * (1 - mix) + x * wave.value() * mix * 1.4f
    }

    /** A growl: the loudness shakes. */
    private class Wobble(hz: Double, private val depth: Float, rate: Int) : Stage() {
        private val wave = Wave(hz, rate)
        override fun next(x: Float) = x * (1 - depth + depth * wave.value())
    }

    private class Echo(ms: Float, private val again: Float, private val mix: Float, rate: Int) : Stage() {
        private val line = FloatArray((rate * ms / 1000).toInt().coerceAtLeast(1))
        private var at = 0

        override fun next(x: Float): Float {
            val old = line[at]
            line[at] = x + old * again
            at = (at + 1) % line.size
            return x + old * mix
        }
    }

    /** Keeps only what is above, or below, [hz]. */
    private class Tone(hz: Double, high: Boolean, rate: Int) : Stage() {
        private val b0: Float
        private val b1: Float
        private val b2: Float
        private val a1: Float
        private val a2: Float
        private var x1 = 0f
        private var x2 = 0f
        private var y1 = 0f
        private var y2 = 0f

        init {
            val w = 2 * PI * hz / rate
            val alpha = sin(w) / (2 * 0.707)
            val c = cos(w)
            val a0 = 1 + alpha
            val edge = if (high) (1 + c) / 2 else (1 - c) / 2
            b0 = (edge / a0).toFloat()
            b1 = ((if (high) -(1 + c) else 1 - c) / a0).toFloat()
            b2 = (edge / a0).toFloat()
            a1 = (-2 * c / a0).toFloat()
            a2 = ((1 - alpha) / a0).toFloat()
        }

        override fun next(x: Float): Float {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1
            x1 = x
            y2 = y1
            y1 = y
            return y
        }
    }
}
