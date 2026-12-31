package com.urinthh.splasm

import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.view.Display
import kotlin.math.roundToInt

/** Connects the tweak switches and this phone's details to [Booster]. */
class Boost(private val context: Context) {

    private val prefs = context.getSharedPreferences("tweaks", Context.MODE_PRIVATE)

    fun isOn(tweak: Tweak) = unavailable(tweak) == null && prefs.getBoolean(tweak.key, tweak.onByDefault)

    fun set(tweak: Tweak, on: Boolean) = prefs.edit().putBoolean(tweak.key, on).apply()

    /** True while some setting still has to be put back. */
    val pending: Boolean get() = prefs.getString("undo", "").orEmpty().isNotBlank()

    fun unavailable(tweak: Tweak): String? = when {
        tweak == Tweak.GAME_MODE && Build.VERSION.SDK_INT < 31 -> "Needs Android 12 or newer."
        tweak == Tweak.REFRESH && maxRefresh() <= 60 -> "Your screen runs at 60 Hz."
        else -> null
    }

    /** Blocking. */
    fun start(shell: IShellService, game: String): BoostReport = booster(shell).boost(
        BoostRequest(
            game = game,
            apps = GameFinder.launchableApps(context)
                .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 }
                .map { it.packageName },
            keep = protectedApps(),
            maxRefresh = maxRefresh(),
            enabled = Tweak.values().filter { isOn(it) }.toSet()
        )
    )

    /** Blocking. */
    fun restore(shell: IShellService): Boolean = booster(shell).restore()

    private fun booster(shell: IShellService) = Booster(
        exec = { command ->
            val answer = shell.exec(command)
            ShellResult(answer.substringBefore('\n').toIntOrNull() ?: -1, answer.substringAfter('\n', ""))
        },
        load = { prefs.getString("undo", "").orEmpty() },
        save = { prefs.edit().putString("undo", it).commit() }
    )

    private fun maxRefresh(): Int =
        context.getSystemService(DisplayManager::class.java)
            .getDisplay(Display.DEFAULT_DISPLAY)
            ?.supportedModes?.maxOfOrNull { it.refreshRate }?.roundToInt() ?: 60

    /** Apps that must keep running: keyboard, home screen, calls, messages, VPN, helpers and voice chat. */
    private fun protectedApps(): Set<String> {
        val apps = mutableSetOf("moe.shizuku.privileged.api", "com.discord")
        val secure = context.contentResolver
        Settings.Secure.getString(secure, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.let { apps.add(it.substringBefore('/')) }
        Settings.Secure.getString(secure, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')?.forEach { apps.add(it.substringBefore('/')) }
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.resolveActivity(home, 0)?.activityInfo?.let { apps.add(it.packageName) }
        runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()?.let { apps.add(it) }
        context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage?.let { apps.add(it) }
        runCatching { WallpaperManager.getInstance(context).wallpaperInfo }.getOrNull()?.let { apps.add(it.packageName) }
        context.packageManager.queryIntentServices(Intent("android.net.VpnService"), 0)
            .forEach { apps.add(it.serviceInfo.packageName) }
        return apps
    }
}
