package com.urinthh.splasm

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/** The Voice Changer page of the Game Panel. */
class VoicePage(private val context: Context, private val main: Handler, back: () -> Unit) {

    private val saved = context.getSharedPreferences("voice", Context.MODE_PRIVATE)
    private val chips = mutableMapOf<Voice, TextView>()
    private lateinit var testChip: TextView
    private lateinit var useChip: TextView
    private lateinit var methodChip: TextView
    private lateinit var note: TextView
    private var busy = false
    private var recording = false
    private var message: String? = null
    private var until = 0L

    /** True while your game is being given the changed voice. */
    var on = false
        private set

    val view: View = build(back)

    private fun dp(value: Int) = context.panelDp(value)

    private fun chosen() = Voice.values().getOrElse(saved.getInt("voice", 0)) { Voice.DEEP }

    private fun method() = saved.getInt("method", VoiceEngine.GAMES)

    private fun chip(label: String, size: Float = 9f, action: () -> Unit) =
        context.panelText(label, size, 0xFFFFFFFF.toInt()).apply {
            gravity = Gravity.CENTER
            context.lightUp(this, false)
            setOnClickListener { action() }
        }

    private fun row(height: Int, top: Int, vararg cells: Pair<View, Float>) = LinearLayout(context).also { line ->
        // or buttons with different letter sizes sit at different heights
        line.isBaselineAligned = false
        for ((cell, weight) in cells) {
            line.addView(cell, LinearLayout.LayoutParams(0, dp(height), weight).apply {
                leftMargin = dp(2)
                rightMargin = dp(2)
            })
        }
        line.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
    }

    private fun build(back: () -> Unit): View {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(9), dp(4), dp(9), dp(4))
        }

        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(chip("‹ BACK") { back() }, LinearLayout.LayoutParams(dp(60), dp(26)))
        head.addView(context.panelText("VOICE CHANGER", 12f, 0xFFFFFFFF.toInt()).apply {
            typeface = context.resources.getFont(R.font.orbitron_bold)
            letterSpacing = 0.12f
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(View(context), LinearLayout.LayoutParams(dp(60), 1))
        column.addView(head, LinearLayout.LayoutParams(-1, dp(30)))

        for (four in Voice.values().toList().chunked(4)) {
            val cells = four.map { voice ->
                val chip = chip(voice.title, 11f) { pick(voice) }
                chips[voice] = chip
                chip to 1f
            }
            column.addView(row(42, 5, *cells.toTypedArray()))
        }

        testChip = chip(TEST, 10.5f, ::test)
        column.addView(row(34, 9, testChip to 1.6f, chip("PLAY AGAIN") { play() } to 1f))

        useChip = chip("USE IN GAME", 11f, ::use).apply {
            typeface = context.resources.getFont(R.font.orbitron_bold)
        }
        column.addView(row(40, 6, useChip to 1f))

        methodChip = chip("METHOD 1", 9f, ::switchMethod)
        column.addView(row(26, 6, methodChip to 1.6f, chip("REPORT", 9f, ::report) to 1f))

        note = context.panelText("", 9.5f, 0xFFCFCFD6.toInt()).apply {
            gravity = Gravity.CENTER
            maxLines = 2
        }
        column.addView(note, LinearLayout.LayoutParams(-1, dp(30)).apply { topMargin = dp(3) })
        return column
    }

    private fun say(text: String, seconds: Int) {
        message = text
        until = SystemClock.elapsedRealtime() + seconds * 1000
        note.text = text
    }

    /** Asks Shizuku what the voice changer is doing and shows it. */
    fun refresh() {
        val state = readVoiceState(runCatching { Shell.service?.voiceState() }.getOrNull().orEmpty())
        on = state != null
        val current = state?.voice ?: chosen()
        for ((voice, chip) in chips) context.lightUp(chip, voice == current)
        useChip.text = if (on) "ON · TAP TO TURN OFF" else "USE IN GAME"
        context.lightUp(useChip, on)
        methodChip.text = if (method() == VoiceEngine.GAMES) "METHOD 1 · GAMES ONLY" else "METHOD 2 · ALL APPS"
        note.text = message?.takeIf { SystemClock.elapsedRealtime() < until } ?: when {
            !Shell.connected -> "Open SPLASM and connect Shizuku first."
            state != null -> voiceWords(state)
            else -> "Tap TEST, say something, then tap the voices."
        }
    }

    private fun pick(voice: Voice) {
        saved.edit().putInt("voice", voice.ordinal).apply()
        val shizuku = Shell.service
        if (shizuku != null) {
            if (on) runCatching { shizuku.voiceSet(voice.ordinal) }
            // the Test recording in this voice
            else thread { runCatching { shizuku.voicePlay(voice.ordinal) } }
        }
        refresh()
    }

    private fun play() {
        val shizuku = Shell.service ?: return refresh()
        val voice = chosen().ordinal
        thread { runCatching { shizuku.voicePlay(voice) } }
    }

    private fun test() {
        val shizuku = Shell.service ?: return refresh()
        if (recording) return
        recording = true
        testChip.text = "SPEAK NOW…"
        context.lightUp(testChip, true)
        say("Say something for 3 seconds.", 6)
        val voice = chosen().ordinal
        thread {
            val answer = runCatching { shizuku.voiceRecord(3) }.getOrNull() ?: "failed|Shizuku stopped."
            runCatching { shizuku.voicePlay(voice) }
            main.post {
                recording = false
                testChip.text = TEST
                context.lightUp(testChip, false)
                say(testWords(answer), 10)
            }
        }
    }

    private fun use() {
        val shizuku = Shell.service ?: return refresh()
        if (busy) return
        busy = true
        val turnOff = on
        say(if (turnOff) "Turning off…" else "Starting…", 6)
        val voice = chosen().ordinal
        val method = method()
        thread {
            val problem = runCatching {
                if (turnOff) {
                    shizuku.voiceStop()
                    ""
                } else {
                    shizuku.voiceStart(voice, gameIds(), method)
                }
            }.getOrElse { "Shizuku stopped." }
            main.post {
                busy = false
                when {
                    problem.isNotEmpty() -> say(problem, 20)
                    turnOff -> say("Your real voice is back. Turn the game's mic off and on.", 8)
                    else -> message = null
                }
                refresh()
            }
        }
    }

    private fun gameIds() = GameFinder.launchableApps(context)
        .filter { GameFinder.isGame(it) }
        .map { it.uid }
        .toIntArray()

    private fun switchMethod() {
        val next = if (method() == VoiceEngine.GAMES) VoiceEngine.EVERY_APP else VoiceEngine.GAMES
        saved.edit().putInt("method", next).apply()
        say(
            if (next == VoiceEngine.GAMES) "Method 1 changes only what games hear."
            else "Method 2 also changes your voice in Messenger and other apps.", 8
        )
        // switch over right away if it is on
        val shizuku = Shell.service
        if (on && shizuku != null) {
            val voice = chosen().ordinal
            thread {
                val problem = runCatching { shizuku.voiceStart(voice, gameIds(), next) }.getOrElse { "Shizuku stopped." }
                main.post { if (problem.isNotEmpty()) say(problem, 20) }
            }
        }
        refresh()
    }

    private fun report() {
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        val details = runCatching { Shell.service?.voiceDetails() }.getOrNull() ?: "Shizuku not connected"
        context.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("SPLASM voice report", "SPLASM $version voice\n$details"))
        Toast.makeText(context, "Copied. Paste it in your chat.", Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val TEST = "● TEST MY VOICE"
    }
}
