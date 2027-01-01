package com.urinthh.splasm

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What a code from Android about a closed app means, in plain words. */
fun exitWords(reason: Int, status: Int): String = when (reason) {
    ApplicationExitInfo.REASON_LOW_MEMORY -> "the phone ran out of memory"
    ApplicationExitInfo.REASON_SIGNALED ->
        if (status == 9) "the phone killed it, usually to free memory" else "it was stopped by signal $status"
    ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "SPLASM crashed (send me the report)"
    ApplicationExitInfo.REASON_ANR -> "SPLASM froze (send me the report)"
    ApplicationExitInfo.REASON_USER_REQUESTED -> "it was closed from recent apps, Settings or a cleaner"
    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "the phone said it used too much"
    ApplicationExitInfo.REASON_EXIT_SELF -> "SPLASM closed itself"
    ApplicationExitInfo.REASON_OTHER -> "the phone's system closed it"
    else -> "closed, code $reason"
}

/** Why SPLASM was closed the last few times, as Android remembers it (Android 11 and newer). */
object Exits {

    private fun recent(context: Context): List<ApplicationExitInfo> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        return runCatching {
            context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(context.packageName, 0, 30)
                .filter { it.processName == context.packageName }
                .take(8)
        }.getOrDefault(emptyList())
    }

    /** The last time, in one line, or null when Android remembers none. */
    fun last(context: Context): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        val exit = recent(context).firstOrNull() ?: return null
        val minutes = (System.currentTimeMillis() - exit.timestamp) / 60_000
        val ago = when {
            minutes < 60 -> "$minutes min ago"
            minutes < 48 * 60 -> "${minutes / 60} h ago"
            else -> "${minutes / 1440} days ago"
        }
        return "${exitWords(exit.reason, exit.status)} ($ago)"
    }

    /** Everything useful for finding out why, to copy and paste. */
    fun report(context: Context): String {
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
        return buildString {
            appendLine("SPLASM ${version.getOrNull()} | ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE}")
            appendLine("ram free=${memory.availMem / 1048576}MB of ${memory.totalMem / 1048576}MB")
            appendLine("keep=${KeepAlive.enabled(context)} shizuku=${Shell.connected}")
            if (Build.VERSION.SDK_INT >= 30) {
                for (exit in recent(context)) {
                    appendLine(
                        "${time.format(Date(exit.timestamp))} reason=${exit.reason} status=${exit.status} " +
                            "importance=${exit.importance} pss=${exit.pss / 1024}MB ${exit.description.orEmpty().take(120)}"
                    )
                }
            }
            context.getSharedPreferences("exits", Context.MODE_PRIVATE).getString("crash", null)?.let {
                appendLine("[last crash]")
                appendLine(it)
            }
        }
    }
}
