package com.urinthh.splasm

/* Readers for "dumpsys media.audio_flinger". Plain Kotlin, so they can be tested. */

// a playing track's row: "yes <client pid> <session> <port> <state> 0x<flags> ..."
private val PLAYING = Regex("\\byes\\s+(\\d+)(?:/\\d+)?\\s+(\\d+)\\s+\\d+\\s+\\S+\\s+0x[0-9A-Fa-f]+")

/** The audio sessions that are playing now and belong to another app. */
fun playingSessions(dump: String, ownPid: Int): Set<Int> =
    PLAYING.findAll(dump)
        .filter { it.groupValues[1].toInt() != ownPid }
        .mapNotNull { it.groupValues[2].toIntOrNull() }
        .filter { it > 0 }
        .toSet()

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
