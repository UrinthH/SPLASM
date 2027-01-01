package com.urinthh.splasm

import android.content.Context
import android.media.AudioManager

/**
 * Turns the phone's call volume all the way up, because voice chat plays on it while your mic is on,
 * and puts it back afterwards.
 */
class CallVolume(context: Context) {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val saved = context.getSharedPreferences("volume", Context.MODE_PRIVATE)

    fun raise() {
        runCatching {
            val stream = AudioManager.STREAM_VOICE_CALL
            // the first value is the one to go back to
            if (!saved.contains(BEFORE)) saved.edit().putInt(BEFORE, audio.getStreamVolume(stream)).apply()
            audio.setStreamVolume(stream, audio.getStreamMaxVolume(stream), 0)
        }
    }

    fun restore() {
        val before = saved.getInt(BEFORE, -1)
        if (before < 0) return
        runCatching { audio.setStreamVolume(AudioManager.STREAM_VOICE_CALL, before, 0) }
        saved.edit().remove(BEFORE).apply()
    }

    private companion object {
        const val BEFORE = "call_before"
    }
}
