package com.urinthh.splasm

import android.content.Context
import android.os.IBinder
import android.os.SystemClock
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/** Runs inside Shizuku's process, so its commands have adb shell rights (not root). */
class ShellService() : IShellService.Stub() {

    private var context: Context? = null

    /** Shizuku uses this one when it can. The voice changer needs the Context. */
    constructor(context: Context) : this() {
        this.context = context
    }

    private val changer by lazy { VoiceEngine(context) }

    // lives here and not in the app, so closing SPLASM leaves it on
    private val sound = VolumeBoost({ shell("dumpsys media.audio_flinger").substringAfter('\n') })

    // SPLASM's process, watched so it can be started again
    private var watched: IBinder? = null
    private var death: IBinder.DeathRecipient? = null
    private val revivals = Revivals()

    @Synchronized
    override fun guard(app: IBinder) {
        if (app == watched) return
        unguard()
        val recipient = IBinder.DeathRecipient { revive(app) }
        if (runCatching { app.linkToDeath(recipient, 0) }.isSuccess) {
            watched = app
            death = recipient
        }
    }

    @Synchronized
    override fun unguard() {
        death?.let { recipient -> runCatching { watched?.unlinkToDeath(recipient, 0) } }
        watched = null
        death = null
    }

    /** The phone closed SPLASM while it should be running: start its service again. */
    private fun revive(app: IBinder) {
        synchronized(this) {
            if (watched != app) return
            watched = null
            death = null
        }
        thread {
            // give the phone a moment to free some memory
            Thread.sleep(2000)
            if (!revivals.allow(SystemClock.elapsedRealtime())) return@thread
            val name = ShellService::class.java.name.substringBeforeLast('.')
            val start = "am start-foreground-service -n $name/.OverlayService -a ${OverlayService.REVIVE}"
            if ("Error" in shell(start)) {
                Thread.sleep(8000)
                shell(start)
            }
        }
    }

    override fun destroy() {
        unguard()
        sound.stop()
        changer.close()
        exitProcess(0)
    }

    override fun exec(command: String): String = shell(command)

    override fun boost(mode: Int, level: Int, voice: Int): String {
        sound.start(mode, level, voice)
        if (!sound.failed) return "ok|${sound.note}"
        val why = sound.describe()
        sound.stop()
        return "failed|$why"
    }

    override fun boostLevels(level: Int, voice: Int) = sound.setLevels(level, voice)

    override fun stopBoost() = sound.stop()

    override fun boostState(): String = if (sound.running) "${sound.mode}|${sound.level}|${sound.voice}" else ""

    override fun boostNote(): String = sound.note

    override fun boostDetails(): String = sound.describe()

    override fun voiceStart(voice: Int, uids: IntArray, method: Int): String =
        changer.start(voiceAt(voice), uids, method)

    override fun voiceSet(voice: Int) {
        changer.voice = voiceAt(voice)
    }

    override fun voiceStop() = changer.stop()

    override fun voiceState(): String = changer.state()

    override fun voiceRecord(seconds: Int): String = changer.record(seconds)

    override fun voicePlay(voice: Int) = changer.play(voiceAt(voice))

    override fun voiceDetails(): String = changer.describe()

    private fun voiceAt(index: Int) = Voice.values().getOrElse(index) { Voice.DEEP }

    /** Returns the exit code on the first line, then the output. */
    private fun shell(command: String): String {
        val process = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        return "${process.waitFor()}\n$output"
    }
}
