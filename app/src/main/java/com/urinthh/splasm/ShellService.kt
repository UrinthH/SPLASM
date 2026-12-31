package com.urinthh.splasm

import kotlin.system.exitProcess

/** Runs inside Shizuku's process, so its commands have adb shell rights (not root). */
class ShellService : IShellService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    /** Returns the exit code on the first line, then the output. */
    override fun exec(command: String): String {
        val process = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        return "${process.waitFor()}\n$output"
    }
}
