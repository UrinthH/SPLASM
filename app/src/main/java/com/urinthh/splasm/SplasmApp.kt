package com.urinthh.splasm

import android.app.Application
import java.util.Date

/** Remembers the last crash, so it can be copied, sent and fixed. */
class SplasmApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                getSharedPreferences("exits", MODE_PRIVATE).edit()
                    .putString("crash", "${Date()} ${error.stackTraceToString().take(2500)}")
                    .commit()
            }
            before?.uncaughtException(thread, error)
        }
    }
}
