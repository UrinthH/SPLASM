package com.urinthh.splasm

import android.content.Context

/** Asks the phone not to close SPLASM while you play. No app can fully force this. */
object KeepAlive {

    const val STEPS = "SPLASM now stays running with a notification. Infinix can still close it, so do these once:\n\n" +
        "1. Open recent apps, long-press SPLASM (or tap the small arrow by its name) and tap Lock.\n\n" +
        "2. Open Phone Master, find Auto-start management and turn SPLASM on.\n\n" +
        "3. Settings > App management > SPLASM > Battery: allow background activity and turn off Stop app when idle.\n\n" +
        "The names can be a little different on your phone."

    private fun prefs(context: Context) = context.getSharedPreferences("keep", Context.MODE_PRIVATE)

    /** On unless you switch it off. */
    fun enabled(context: Context): Boolean = prefs(context).getBoolean("on", true)

    fun set(context: Context, on: Boolean) = prefs(context).edit().putBoolean("on", on).apply()

    /** Blocking, through Shizuku: takes SPLASM off the battery restrictions. */
    fun allow(context: Context) {
        val app = context.packageName
        Shell.exec(
            "cmd deviceidle whitelist +$app; cmd appops set $app RUN_IN_BACKGROUND allow; " +
                "cmd appops set $app RUN_ANY_IN_BACKGROUND allow; am set-standby-bucket $app active"
        )
    }

    fun disallow(context: Context) {
        Shell.exec("cmd deviceidle whitelist -${context.packageName}")
    }
}
