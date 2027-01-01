package com.urinthh.splasm

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.Process
import android.annotation.TargetApi

/**
 * Makes sound louder with an Android audio effect on each app that is playing, found through Shizuku.
 * That takes in game sound and voice chat. There are two kinds:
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

    /** The boost in decibels. */
    var level = 0
        private set

    /** What happened, in a few words, for the slider. */
    @Volatile
    var note = ""
        private set

    @Volatile
    var running = false
        private set

    private var error = ""
    private val effects = HashMap<Int, AudioEffect>()
    private var scanner: Thread? = null

    /** True when the phone refused every effect. */
    val failed: Boolean
        @Synchronized get() = error.isNotEmpty() && effects.isEmpty()

    @Synchronized
    fun start(mode: Int, decibels: Int) {
        stop()
        this.mode = if (mode == LOUD) LOUD else SMART
        level = decibels.coerceIn(0, MAX)
        error = ""
        running = true
        boostPlaying(dump())
        scanner = Thread { scan() }.also { it.start() }
    }

    @Synchronized
    fun setLevel(decibels: Int) {
        level = decibels.coerceIn(0, MAX)
        effects.values.forEach { runCatching { gain(it) } }
    }

    @Synchronized
    fun stop() {
        running = false
        scanner?.interrupt()
        scanner = null
        effects.values.forEach { runCatching { it.release() } }
        effects.clear()
    }

    @Synchronized
    fun describe(): String =
        "mode=$mode level=$level sessions=${effects.keys} " +
            "kinds=${effects.values.map { it.javaClass.simpleName }} " +
            "control=${effects.values.map { runCatching { it.hasControl() }.getOrNull() }} note=$note error=$error"

    /** A phone that refuses the SMART effect still gets the loudness one. */
    private fun attach(session: Int): Boolean =
        (mode == SMART && Build.VERSION.SDK_INT >= 28 && put(session) { smart(session) }) ||
            put(session) { LoudnessEnhancer(session) }

    private fun put(session: Int, make: () -> AudioEffect): Boolean = runCatching {
        val effect = make()
        effects[session] = effect
        gain(effect)
        check(effect.setEnabled(true) == AudioEffect.SUCCESS) { "not switched on" }
        true
    }.getOrElse {
        error = "${it.javaClass.simpleName}: ${it.message}"
        effects.remove(session)?.let { old -> runCatching { old.release() } }
        false
    }

    private fun gain(effect: AudioEffect) {
        if (effect is LoudnessEnhancer) {
            effect.setTargetGain(level * 100)
        } else if (Build.VERSION.SDK_INT >= 28 && effect is DynamicsProcessing) {
            smartBands(level).forEachIndexed { index, band ->
                effect.setMbcBandAllChannelsTo(
                    index,
                    DynamicsProcessing.MbcBand(
                        true, band.top, 3f, 90f, band.ratio, band.threshold, 6f, -90f, 1f, 0f, band.gain
                    )
                )
            }
        }
    }

    /** A footstep tone, then a compressor (set by [gain]), then a limiter right under full volume. */
    @TargetApi(28)
    private fun smart(session: Int): AudioEffect {
        val config = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
            true, SMART_TONE.size,
            true, smartBands(0).size,
            false, 0,
            true
        ).build()
        return DynamicsProcessing(0, session, config).apply {
            val tone = DynamicsProcessing.Eq(true, true, SMART_TONE.size)
            SMART_TONE.forEachIndexed { index, (top, decibels) ->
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
        val found = playingSessions(answer, Process.myPid())
        found.filter { it !in effects }.forEach { attach(it) }
        val plain = mode == SMART && effects.values.any { it is LoudnessEnhancer }
        note = when {
            found.isEmpty() -> "No sound is playing yet."
            effects.isEmpty() -> "Your phone did not allow the boost."
            plain -> "Boosting ${effects.size} sound(s). Smart was refused, using Loud."
            else -> "Boosting ${effects.size} sound(s)."
        }
    }

    companion object {
        const val MAX = 20
        const val SMART = 1
        const val LOUD = 2
    }
}
