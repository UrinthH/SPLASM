package com.urinthh.splasm

/**
 * The app's side of the volume booster. With Shizuku it runs inside Shizuku's process, so it stays on
 * when SPLASM is closed. Without Shizuku, or with that switched off, it runs inside SPLASM.
 */
class BoostControl(changed: () -> Unit) {

    private val local = VolumeBoost(
        { if (Shell.connected) Shell.exec("dumpsys media.audio_flinger").output else null },
        changed
    )

    /** True while the booster runs inside Shizuku. */
    var stays = false
        private set
    var mode = VolumeBoost.SMART
        private set

    /** The boost of games and of voice chat, in decibels. */
    var level = 0
        private set
    var voice = 0
        private set
    private var remoteNote = ""

    val note: String get() = if (stays) remoteNote else local.note

    val running: Boolean get() = stays || local.running

    fun start(mode: Int, game: Int, voice: Int, keep: Boolean) {
        stop()
        this.mode = mode
        level = game.coerceIn(0, VolumeBoost.MAX)
        this.voice = voice.coerceIn(0, VolumeBoost.VOICE_MAX)
        val shizuku = Shell.service
        if (keep && shizuku != null) {
            val answer = runCatching { shizuku.boost(mode, level, this.voice) }.getOrNull()
            if (answer?.startsWith("ok|") == true) {
                stays = true
                remoteNote = answer.removePrefix("ok|")
                return
            }
        }
        local.start(mode, level, this.voice)
    }

    /** Takes over a booster still running in Shizuku from before SPLASM was closed. */
    fun adopt(): Boolean {
        val state = runCatching { Shell.service?.boostState() }.getOrNull().orEmpty().split('|')
        val found = state.getOrNull(0)?.toIntOrNull() ?: return false
        local.stop()
        mode = found
        level = state.getOrNull(1)?.toIntOrNull() ?: 0
        voice = state.getOrNull(2)?.toIntOrNull() ?: 0
        stays = true
        refresh()
        return true
    }

    fun setLevels(game: Int, voice: Int) {
        level = game.coerceIn(0, VolumeBoost.MAX)
        this.voice = voice.coerceIn(0, VolumeBoost.VOICE_MAX)
        if (stays) runCatching { Shell.service?.boostLevels(level, this.voice) }
        else local.setLevels(level, this.voice)
    }

    /** Asks Shizuku what its booster is doing. */
    fun refresh() {
        if (stays) remoteNote = runCatching { Shell.service?.boostNote() }.getOrNull() ?: "Shizuku stopped."
    }

    /** The slider is going away: a booster inside Shizuku carries on. */
    fun detach() {
        local.stop()
        stays = false
    }

    /** Back to normal sound, wherever the booster runs. */
    fun stop() {
        runCatching { Shell.service?.stopBoost() }
        detach()
    }

    fun describe(): String =
        if (stays) "where=shizuku " + runCatching { Shell.service?.boostDetails() }.getOrNull()
        else "where=splasm " + local.describe()
}
