package com.urinthh.splasm

import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager

/** Apps that must keep running: keyboard, home screen, calls, messages, VPN, helpers and voice chat. */
fun protectedApps(context: Context): Set<String> {
    val apps = mutableSetOf(context.packageName, "moe.shizuku.privileged.api", "com.discord")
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
