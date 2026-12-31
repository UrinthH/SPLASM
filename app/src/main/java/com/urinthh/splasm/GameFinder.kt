package com.urinthh.splasm

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.os.Build

data class Game(val packageName: String, val label: String, val icon: Drawable)

/**
 * Finds the installed games. An app counts when Android marks it as a game, or when it is on
 * the list below (some games forget to say so).
 */
object GameFinder {

    private val knownGames = setOf(
        "com.tencent.ig", "com.pubg.krmobile", "com.vng.pubgmobile", "com.rekoo.pubgm",
        "com.pubg.imobile", "com.tencent.iglite",
        "com.activision.callofduty.shooter", "com.garena.game.codm",
        "com.dts.freefireth", "com.dts.freefiremax",
        "com.mobile.legends", "com.riotgames.league.wildrift", "com.levelinfinite.sgameGlobal",
        "com.miHoYo.GenshinImpact", "com.HoYoverse.hkrpgoversea", "com.HoYoverse.Nap",
        "com.mojang.minecraftpe", "com.roblox.client", "com.innersloth.spacemafia",
        "com.supercell.brawlstars", "com.supercell.clashofclans", "com.supercell.clashroyale",
        "com.ea.gp.fifamobile", "jp.konami.pesam"
    )

    fun launchableApps(context: Context): List<ApplicationInfo> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return context.packageManager.queryIntentActivities(launcher, 0)
            .mapNotNull { it.activityInfo?.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != context.packageName }
    }

    /** Blocking. Call it from a background thread. */
    fun find(context: Context): List<Game> {
        val pm = context.packageManager
        return launchableApps(context)
            .filter { isGame(it) }
            .map { Game(it.packageName, pm.getApplicationLabel(it).toString(), pm.getApplicationIcon(it)) }
            .sortedBy { it.label.lowercase() }
    }

    @Suppress("DEPRECATION")
    private fun isGame(app: ApplicationInfo): Boolean =
        app.packageName in knownGames ||
            (Build.VERSION.SDK_INT >= 26 && app.category == ApplicationInfo.CATEGORY_GAME) ||
            app.flags and ApplicationInfo.FLAG_IS_GAME != 0
}
