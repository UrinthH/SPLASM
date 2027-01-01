package com.urinthh.splasm

/*
 * Android keeps each app's graphics driver in two comma lists that line up: the apps, and "angle" or
 * "native" for each. Plain Kotlin, so it can be tested.
 */

const val DRIVER_APPS = "angle_gl_driver_selection_pkgs"
const val DRIVER_VALUES = "angle_gl_driver_selection_values"

private fun pairs(apps: String, values: String): List<Pair<String, String>> {
    fun list(text: String) = if (text == "null") emptyList() else text.split(',').filter { it.isNotBlank() }
    return list(apps).zip(list(values))
}

/** The driver chosen for [app]: "angle", "native", or nothing when the phone decides. */
fun driverOf(apps: String, values: String, app: String): String? =
    pairs(apps, values).firstOrNull { it.first == app }?.second?.takeIf { it != "default" }

/** Both lists with [app] set to [driver], or taken out when it is null. Other apps stay as they are. */
fun withDriver(apps: String, values: String, app: String, driver: String?): Pair<String, String> {
    val kept = pairs(apps, values).filter { it.first != app }
    val all = if (driver == null) kept else kept + (app to driver)
    return all.joinToString(",") { it.first } to all.joinToString(",") { it.second }
}

/** What can be done to one game under Shader Optimization. [driver] is what Android calls it. */
enum class GameChoice(val title: String, val detail: String, val driver: String?) {
    PRECOMPILE("Precompile game", "Compiles the game's app code ahead of time. Can shorten some loading hitches.", null),
    ANGLE("Use ANGLE driver", "Runs OpenGL ES on top of Vulkan. Helps some phones, hurts others.", "angle"),
    NATIVE("Use native GPU driver", "Forces the phone maker's own graphics driver.", "native"),
    DEFAULT("System default driver", "Removes this game's driver choice.", null)
}
