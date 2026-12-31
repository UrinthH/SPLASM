package com.urinthh.splasm

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build

object Optimizer {

    /** From Android 14 an app can no longer close other apps this way. Shizuku will handle that. */
    val canClearApps: Boolean get() = Build.VERSION.SDK_INT < 34

    /** Asks Android to stop the background processes of other user apps. Blocking. */
    fun clearBackgroundApps(context: Context, game: String) {
        if (!canClearApps) return
        val manager = context.getSystemService(ActivityManager::class.java)
        GameFinder.launchableApps(context)
            .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 && it.packageName != game }
            .forEach { manager.killBackgroundProcesses(it.packageName) }
    }
}
