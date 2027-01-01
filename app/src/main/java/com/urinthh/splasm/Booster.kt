package com.urinthh.splasm

data class ShellResult(val code: Int, val output: String)

/**
 * Runs the commands behind the tweaks. Before anything is changed, the way back is saved,
 * so RESET still works after SPLASM was closed.
 */
class Booster(
    private val exec: (String) -> ShellResult,
    private val load: () -> String,
    private val save: (String) -> Unit
) {
    private data class Undo(val tweak: String, val key: String, val command: String)

    /** The tweaks that currently have something to put back. */
    fun active(): Set<String> = entries().map { it.tweak }.toSet()

    fun setting(tweak: String, space: String, name: String, value: String): Boolean {
        val old = get(space, name) ?: return false
        val back = if (old == "null" || old.isEmpty()) "settings delete $space $name" else "settings put $space $name $old"
        return change(tweak, "$space/$name", "settings put $space $name $value", back)
    }

    /** Takes a setting away, remembering it for RESET. */
    fun remove(tweak: String, space: String, name: String): Boolean {
        val old = get(space, name) ?: return false
        if (old == "null" || old.isEmpty()) return true
        return change(tweak, "$space/$name", "settings delete $space $name", "settings put $space $name $old")
    }

    /** A setting's value, "null" when unset, or nothing when it can't be read safely. */
    fun get(space: String, name: String): String? {
        val result = exec("settings get $space $name")
        val value = result.output.trim()
        return value.takeIf { result.code == 0 && SAFE.matches(it) }
    }

    /** Runs a command that has its own way back. The first way back saved for a key wins. */
    fun change(tweak: String, key: String, command: String, back: String): Boolean {
        val before = entries()
        val added = before.none { it.key == key }
        if (added) store(before + Undo(tweak, key, back))
        val ok = execute(command)
        if (!ok && added) forget(key)
        return ok
    }

    fun execute(command: String): Boolean {
        val result = exec(command)
        return result.code == 0 && !PROBLEM.containsMatchIn(result.output)
    }

    fun output(command: String): String = exec(command).output

    fun forget(key: String) = store(entries().filterNot { it.key == key })

    /** Puts back one tweak, or all of them. What fails stays saved, so it can be tried again. */
    fun reset(tweak: String? = null): Boolean {
        val all = entries()
        val failed = all.reversed()
            .filter { tweak == null || it.tweak == tweak }
            .filter { exec(it.command).code != 0 }
        store(all.filter { (tweak != null && it.tweak != tweak) || it in failed })
        return failed.isEmpty()
    }

    private fun entries(): List<Undo> = load().lines().mapNotNull { line ->
        val parts = line.split('\t')
        if (parts.size == 3) Undo(parts[0], parts[1], parts[2]) else null
    }

    private fun store(entries: List<Undo>) =
        save(entries.joinToString("\n") { "${it.tweak}\t${it.key}\t${it.command}" })

    private companion object {
        val SAFE = Regex("[A-Za-z0-9._,:\\-]*")
        val PROBLEM = Regex("exception|not supported|unknown command|permission denial|failed|failure", RegexOption.IGNORE_CASE)
    }
}

/** Memory in MB per app, heaviest first, read from the output of "ps -A -o RSS,NAME". */
fun memoryUse(ps: String, apps: Set<String>): List<Pair<String, Long>> =
    ps.lineSequence()
        .mapNotNull { line ->
            val parts = line.trim().split(Regex("\\s+"))
            val kilobytes = parts.getOrNull(0)?.toLongOrNull()
            val app = parts.getOrNull(1)?.substringBefore(':')
            if (kilobytes != null && app != null && app in apps) app to kilobytes else null
        }
        .groupBy({ it.first }, { it.second })
        .map { it.key to it.value.sum() / 1024 }
        .sortedByDescending { it.second }
