package com.urinthh.splasm

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.Process

/**
 * Makes sound louder with Android audio effects. Phones differ in which effect they really apply, so
 * there are three methods to try:
 * 1. a loudness effect on everything the phone plays
 * 2. a gain and limiter effect on everything the phone plays
 * 3. a loudness effect on each app that is playing, found through Shizuku
 */
class VolumeBoost(
    /** The audio system's dump, or null without Shizuku. */
    private val dump: () -> String?,
    private val changed: () -> Unit = {}
) {

    var method = 1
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
    fun start(method: Int, decibels: Int) {
        stop()
        this.method = method
        level = decibels.coerceIn(0, MAX)
        error = ""
        running = true
        if (method == 3) {
            boostPlaying(dump())
            scanner = Thread { scan() }.also { it.start() }
        } else {
            note = if (attach(0)) "On. Play a sound to hear it." else "Your phone did not allow this method."
        }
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
        "method=$method level=$level sessions=${effects.keys} " +
            "control=${effects.values.map { runCatching { it.hasControl() }.getOrNull() }} note=$note error=$error"

    private fun attach(session: Int): Boolean = runCatching {
        val effect = if (method == 2 && Build.VERSION.SDK_INT >= 28) dynamics(session) else LoudnessEnhancer(session)
        effects[session] = effect
        gain(effect)
        effect.setEnabled(true) == AudioEffect.SUCCESS
    }.getOrElse {
        error = "${it.javaClass.simpleName}: ${it.message}"
        false
    }.also { ok -> if (!ok) effects.remove(session)?.let { runCatching { it.release() } } }

    private fun gain(effect: AudioEffect) {
        if (effect is LoudnessEnhancer) {
            effect.setTargetGain(level * 100)
        } else if (Build.VERSION.SDK_INT >= 28 && effect is DynamicsProcessing) {
            effect.setInputGainAllChannelsTo(level.toFloat())
        }
    }

    /** Extra gain with a limiter right under full volume, so loud sounds do not turn into noise. */
    private fun dynamics(session: Int): AudioEffect {
        val config = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, false, 0, false, 0, false, 0, true
        ).build()
        return DynamicsProcessing(0, session, config).apply {
            setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -1f, 0f))
        }
    }

    /** Method 3: games start and stop sounds, so look again every few seconds. */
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
            note = "Method 3 needs Shizuku."
            return
        }
        val found = playingSessions(answer, Process.myPid())
        found.filter { it !in effects }.forEach { attach(it) }
        note = when {
            found.isEmpty() -> "No sound is playing yet."
            effects.isEmpty() -> "Your phone did not allow this method."
            else -> "Boosting ${effects.size} sound(s)."
        }
    }

    companion object {
        const val MAX = 50
        const val METHODS = 3
    }
}
