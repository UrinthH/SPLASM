package com.urinthh.splasm

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.Process
import android.annotation.TargetApi

/**
 * Makes sound louder with an Android audio effect on each app that is playing, found through Shizuku.
 * Game sound and voice chat have their own levels. There are two kinds of boost:
 * SMART lifts quiet sounds such as footsteps and voices, and holds loud ones such as gunshots down.
 * LOUD raises everything with Android's loudness effect.
 */
class VolumeBoost(
    /** The audio system's dump, or null without Shizuku. */
    private val dump: () -> String?,
    private val changed: () -> Unit = {}
) {

    var mode = SMART
        private set

    /** The boost of games and other sound, in decibels. */
    var level = 0
        private set

    /** The boost of voice chat, in decibels. */
    var voice = 0
        private set

    /** What happened, in a few words, for the slider. */
    @Volatile
    var note = ""
        private set

    @Volatile
    var running = false
        private set

    private var error = ""
    private class Boost(val effect: AudioEffect, val voice: Boolean)
    private val effects = HashMap<Int, Boost>()
    private var scanner: Thread? = null

    /** True when the phone refused every effect. */
    val failed: Boolean
        @Synchronized get() = error.isNotEmpty() && effects.isEmpty()

    @Synchronized
    fun start(mode: Int, game: Int, voice: Int) {
        stop()
        this.mode = if (mode == LOUD) LOUD else SMART
        level = game.coerceIn(0, MAX)
        this.voice = voice.coerceIn(0, VOICE_MAX)
        error = ""
        running = true
        boostPlaying(dump())
        scanner = Thread { scan() }.also { it.start() }
    }

    @Synchronized
    fun setLevels(game: Int, voice: Int) {
        // one of them coming up from zero has sounds to be found
        val wake = (level == 0 && game > 0) || (this.voice == 0 && voice > 0)
        level = game.coerceIn(0, MAX)
        this.voice = voice.coerceIn(0, VOICE_MAX)
        for ((session, boost) in effects.entries.toList()) {
            if (decibels(boost.voice) == 0) release(session) else runCatching { gain(boost) }
        }
        if (wake && running) boostPlaying(dump())
    }

    @Synchronized
    fun stop() {
        running = false
        scanner?.interrupt()
        scanner = null
        effects.keys.toList().forEach { release(it) }
    }

    @Synchronized
    fun describe(): String =
        "mode=$mode game=$level voice=$voice note=$note error=$error " +
            effects.entries.joinToString(" ") { (session, boost) ->
                val kind = boost.effect.javaClass.simpleName
                val control = runCatching { boost.effect.hasControl() }.getOrNull()
                "[$session ${if (boost.voice) "voice" else "game"} $kind control=$control]"
            }

    private fun decibels(voiceSound: Boolean) = if (voiceSound) voice else level

    private fun release(session: Int) {
        effects.remove(session)?.let { runCatching { it.effect.release() } }
    }

    /** A phone that refuses the SMART effect still gets the loudness one. */
    private fun attach(session: Int, voiceSound: Boolean): Boolean =
        (mode == SMART && Build.VERSION.SDK_INT >= 28 && put(session, voiceSound) { smart(session, voiceSound) }) ||
            put(session, voiceSound) { LoudnessEnhancer(session) }

    private fun put(session: Int, voiceSound: Boolean, make: () -> AudioEffect): Boolean = runCatching {
        val boost = Boost(make(), voiceSound)
        effects[session] = boost
        gain(boost)
        check(boost.effect.setEnabled(true) == AudioEffect.SUCCESS) { "not switched on" }
        true
    }.getOrElse {
        error = "${it.javaClass.simpleName}: ${it.message}"
        release(session)
        false
    }

    private fun gain(boost: Boost) {
        val decibels = decibels(boost.voice)
        val effect = boost.effect
        if (effect is LoudnessEnhancer) {
            effect.setTargetGain(decibels * 100)
        } else if (Build.VERSION.SDK_INT >= 28 && effect is DynamicsProcessing) {
            // a big lift would also raise the hiss behind a voice, so the quietest noise is pushed down
            val gate = if (boost.voice) -70f else -90f
            val expand = if (boost.voice) 2f else 1f
            smartBands(decibels).forEachIndexed { index, band ->
                effect.setMbcBandAllChannelsTo(
                    index,
                    DynamicsProcessing.MbcBand(
                        true, band.top, 3f, 90f, band.ratio, band.threshold, 6f, gate, expand, 0f, band.gain
                    )
                )
            }
        }
    }

    /** A tone for footsteps or voices, a compressor (set by [gain]), then a limiter right under full volume. */
    @TargetApi(28)
    private fun smart(session: Int, voiceSound: Boolean): AudioEffect {
        val shape = if (voiceSound) VOICE_TONE else SMART_TONE
        val config = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
            true, shape.size,
            true, smartBands(0).size,
            false, 0,
            true
        ).build()
        return DynamicsProcessing(0, session, config).apply {
            val tone = DynamicsProcessing.Eq(true, true, shape.size)
            shape.forEachIndexed { index, (top, decibels) ->
                tone.setBand(index, DynamicsProcessing.EqBand(true, top, decibels))
            }
            setPreEqAllChannelsTo(tone)
            setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -1f, 0f))
        }
    }

    /** Games and voice chat start and stop sounds, so look again every few seconds. */
    private fun scan() {
        try {
            while (!Thread.currentThread().isInterrupted) {
                Thread.sleep(3000)
                val answer = dump()
                synchronized(this) {
                    if (Thread.currentThread() !== scanner) return
                    boostPlaying(answer)
                }
                changed()
            }
        } catch (e: InterruptedException) {
            // switched off
        }
    }

    private fun boostPlaying(answer: String?) {
        if (answer == null) {
            note = "Needs Shizuku."
            return
        }
        val found = playingSounds(answer, Process.myPid())
        for ((session, voiceSound) in found) {
            if (effects[session]?.voice == voiceSound) continue
            release(session)
            if (decibels(voiceSound) > 0) attach(session, voiceSound)
        }
        val games = effects.values.count { !it.voice }
        val voices = effects.values.count { it.voice }
        val plain = mode == SMART && effects.values.any { it.effect is LoudnessEnhancer }
        note = when {
            found.isEmpty() -> "No sound is playing yet."
            effects.isEmpty() && error.isNotEmpty() -> "Your phone did not allow the boost."
            effects.isEmpty() -> "Waiting for ${if (voice > 0) "voice chat" else "game sound"}."
            plain -> "Boosting $games game, $voices call. Smart refused, using Loud."
            else -> "Boosting $games game, $voices call."
        }
    }

    companion object {
        const val MAX = 20
        const val VOICE_MAX = 30
        const val SMART = 1
        const val LOUD = 2
    }
}
