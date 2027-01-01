package com.urinthh.splasm

import kotlin.system.exitProcess

/** Runs inside Shizuku's process, so its commands have adb shell rights (not root). */
class ShellService : IShellService.Stub() {

    // lives here and not in the app, so closing SPLASM leaves it on
    private val sound = VolumeBoost({ shell("dumpsys media.audio_flinger").substringAfter('\n') })

    override fun destroy() {
        sound.stop()
        exitProcess(0)
    }

    override fun exec(command: String): String = shell(command)

    override fun boost(method: Int, level: Int): String {
        sound.start(method, level)
        if (!sound.failed) return "ok|${sound.note}"
        val why = sound.describe()
        sound.stop()
        return "failed|$why"
    }

    override fun boostLevel(level: Int) = sound.setLevel(level)

    override fun stopBoost() = sound.stop()

    override fun boostState(): String = if (sound.running) "${sound.method}|${sound.level}" else ""

    override fun boostNote(): String = sound.note

    override fun boostDetails(): String = sound.describe()

    /** Returns the exit code on the first line, then the output. */
    private fun shell(command: String): String {
        val process = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        return "${process.waitFor()}\n$output"
    }
}
