package com.urinthh.splasm

/* Readers for "dumpsys media.audio_flinger". Plain Kotlin, so they can be tested. */

// a playing track's row: "yes <client pid> <session> <port> <state> 0x<flags>", then on most phones
// "<format> <channels> <rate> <stream type> <usage> <content type>"
private val PLAYING = Regex(
    "\\byes\\s+(\\d+)(?:/\\d+)?\\s+(\\d+)\\s+\\d+\\s+\\S+\\s+0x[0-9A-Fa-f]+" +
        "(?:\\s+[0-9A-Fa-f]{8}\\s+[0-9A-Fa-f]{8}\\s+\\d+\\s+(\\d+)\\s+([0-9A-Fa-f]+))?"
)

// Android's numbers for voice chat: the stream types "voice call" and "bluetooth call", and the
// usages "voice communication" and its signalling
private val VOICE_STREAMS = setOf("0", "6")
private val VOICE_USAGES = setOf("2", "3")

/**
 * The audio sessions that are playing now and belong to another app. The value is true for voice
 * chat or a call inside an app.
 */
fun playingSounds(dump: String, ownPid: Int): Map<Int, Boolean> {
    val found = LinkedHashMap<Int, Boolean>()
    for (row in PLAYING.findAll(dump)) {
        val (pid, session, stream, usage) = row.destructured
        val id = session.toIntOrNull() ?: continue
        if (pid.toInt() == ownPid || id <= 0) continue
        val voice = stream in VOICE_STREAMS || usage in VOICE_USAGES
        found[id] = voice || found[id] == true
    }
    return found
}

/** The lines that tell where sound is played and which effects are on it. */
fun soundLines(dump: String, limit: Int = 90): List<String> {
    val wanted = listOf(
        "Output thread", "Input thread", "Mmap", "Standby:", "Tracks of which", "Type     Id",
        "effect chain", "Effect chain", "- name:", "Session State", "AudioStreamOut"
    )
    val row = Regex("\\b(yes|no)\\s+\\d+(/\\d+)?\\s+\\d+\\s+\\d+\\s+\\S+\\s+0x")
    var input = false
    return dump.lineSequence()
        .filter { line ->
            // recording threads say nothing about what you hear
            if (line.startsWith("Input thread")) input = true
            if (line.startsWith("Output thread") || line.startsWith("Mmap")) input = false
            !input && (wanted.any { it in line } || row.containsMatchIn(line))
        }
        .map { it.trimEnd().take(130) }
        .take(limit)
        .toList()
}
