package com.urinthh.splasm

/** The switches in the Tweaks panel. */
enum class Tweak(val key: String, val title: String, val detail: String, val onByDefault: Boolean) {
    CLEAR("clear", "Clear background apps", "Frees memory before the game starts.", true),
    DEEP("deep", "Deep clean", "Force-stops other apps. Their alarms and messages stop until you open them again.", false),
    GAME_MODE("game_mode", "Game performance mode", "Works only if your phone or the game supports it.", true),
    REFRESH("refresh", "Highest refresh rate", "Keeps the screen at its top speed. Uses more battery.", true),
    DND("dnd", "Do Not Disturb", "Priority calls and alarms can still ring.", false),
    ANIMATIONS("animations", "Faster animations", "Menus feel quicker. Game FPS stays the same.", false)
}

data class ShellResult(val code: Int, val output: String)

data class BoostReport(val applied: List<Tweak>, val failed: List<Tweak>)

data class BoostRequest(
    val game: String,
    val apps: List<String>,
    val keep: Set<String>,
    val maxRefresh: Int,
    val enabled: Set<Tweak>
)

/**
 * The commands behind the tweaks. Before a setting is changed, the way to put it back is saved,
 * so it survives even if SPLASM is closed while you play.
 */
class Booster(
    private val exec: (String) -> ShellResult,
    private val load: () -> String,
    private val save: (String) -> Unit
) {

    fun boost(request: BoostRequest): BoostReport {
        restore()
        val applied = mutableListOf<Tweak>()
        val failed = mutableListOf<Tweak>()
        for (tweak in Tweak.values()) {
            if (tweak !in request.enabled) continue
            if (apply(tweak, request)) applied.add(tweak) else failed.add(tweak)
        }
        return BoostReport(applied, failed)
    }

    /** Puts everything back. What fails stays on the list and is tried again next time. */
    fun restore(): Boolean {
        val left = entries().filter { exec(it.substringAfter('\t')).code != 0 }
        save(left.joinToString("\n"))
        return left.isEmpty()
    }

    private fun apply(tweak: Tweak, request: BoostRequest): Boolean = when (tweak) {
        Tweak.CLEAR -> each(request, "kill")
        Tweak.DEEP -> each(request, "force-stop")
        Tweak.GAME_MODE -> PACKAGE.matches(request.game) && run {
            remember("game:${request.game}", "cmd game mode standard ${request.game} || true")
            succeeds("cmd game mode performance ${request.game}")
        }
        Tweak.REFRESH -> request.maxRefresh > 60 &&
            listOf("peak_refresh_rate", "min_refresh_rate")
                .map { change("system", it, "${request.maxRefresh}.0") }
                .all { it }
        Tweak.DND -> when (read("global", "zen_mode")) {
            null -> false
            "0" -> {
                remember("dnd", "cmd notification set_dnd off")
                succeeds("cmd notification set_dnd priority")
            }
            else -> true // already on: leave it the way you set it
        }
        Tweak.ANIMATIONS ->
            listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
                .map { change("global", it, "0.5") }
                .all { it }
    }

    /** Runs "cmd activity <action>" on every other app. The game and protected apps are skipped. */
    private fun each(request: BoostRequest, action: String): Boolean {
        val targets = request.apps.filter {
            it != request.game && it !in request.keep && PACKAGE.matches(it)
        }
        if (targets.isEmpty()) return true
        return succeeds(targets.joinToString("; ") { "cmd activity $action $it" })
    }

    private fun succeeds(command: String): Boolean {
        val result = exec(command)
        return result.code == 0 && !PROBLEM.containsMatchIn(result.output)
    }

    private fun read(space: String, name: String): String? {
        val result = exec("settings get $space $name")
        val value = result.output.trim()
        return value.takeIf { result.code == 0 && (it == "null" || NUMBER.matches(it)) }
    }

    private fun change(space: String, name: String, value: String): Boolean {
        val old = read(space, name) ?: return false
        val undo = if (old == "null") "settings delete $space $name" else "settings put $space $name $old"
        remember("$space/$name", undo)
        return succeeds("settings put $space $name $value")
    }

    private fun entries(): List<String> = load().lines().filter { it.isNotBlank() }

    /** The first saved value wins, so a second boost never saves a boosted value as the original. */
    private fun remember(key: String, undo: String) {
        val now = entries()
        if (now.none { it.startsWith("$key\t") }) save((now + "$key\t$undo").joinToString("\n"))
    }

    private companion object {
        val PACKAGE = Regex("[A-Za-z0-9._]+")
        val NUMBER = Regex("-?\\d+(\\.\\d+)?")
        val PROBLEM = Regex("exception|not supported|unknown command|permission denial|failed", RegexOption.IGNORE_CASE)
    }
}
