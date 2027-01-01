package com.urinthh.splasm

import android.media.audiofx.AudioEffect
import android.media.audiofx.LoudnessEnhancer

/**
 * Makes all sound louder with one effect on the phone's whole audio output. Android moves a game off
 * its fast sound path when such an effect is already running, so start this before the game. Not
 * every phone allows it.
 */
class VolumeBoost {
    private var effect: LoudnessEnhancer? = null

    /** The boost in decibels, or zero when off. */
    var level = 0
        private set

    fun start(decibels: Int): Boolean {
        stop()
        runCatching {
            // 0 is the output everything is mixed into
            val enhancer = LoudnessEnhancer(0)
            effect = enhancer
            enhancer.setTargetGain(decibels * 100)
            if (enhancer.setEnabled(true) == AudioEffect.SUCCESS) level = decibels
        }
        if (level == 0) stop()
        return level > 0
    }

    fun stop() {
        effect?.let { runCatching { it.release() } }
        effect = null
        level = 0
    }
}
