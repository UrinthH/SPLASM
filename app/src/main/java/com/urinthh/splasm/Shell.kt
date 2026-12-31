package com.urinthh.splasm

/** The service running through Shizuku, shared by the screen and the overlays. */
object Shell {
    @Volatile
    var service: IShellService? = null

    val connected: Boolean get() = service != null

    /** Blocking. Returns code -1 when Shizuku is not connected. */
    fun exec(command: String): ShellResult {
        val answer = runCatching { service?.exec(command) }.getOrNull() ?: return ShellResult(-1, "")
        return ShellResult(answer.substringBefore('\n').toIntOrNull() ?: -1, answer.substringAfter('\n', ""))
    }
}
