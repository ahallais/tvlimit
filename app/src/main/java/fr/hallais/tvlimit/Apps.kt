package fr.hallais.tvlimit

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.provider.Settings

class App(val pkg: String, val name: String, val icon: Drawable)

/** Apps that can be limited: everything that can be launched, plus Settings, minus this app and the home screen. */
fun listApps(context: Context): List<App> {
    val pm = context.packageManager
    val main = Intent(Intent.ACTION_MAIN)
    val home = pm.resolveActivity(Intent(main).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
    val launchable = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
        .flatMap { pm.queryIntentActivities(Intent(main).addCategory(it), 0) }
    val settings = listOfNotNull(pm.resolveActivity(Intent(Settings.ACTION_SETTINGS), 0))
    return (launchable + settings)
        .map { it.activityInfo.applicationInfo }
        .distinctBy { it.packageName }
        .filter { it.packageName != context.packageName && it.packageName != home?.activityInfo?.packageName }
        .map { App(it.packageName, it.loadLabel(pm).toString(), it.loadIcon(pm)) }
        .sortedBy { it.name.lowercase() }
}

/** Apps with a limit or blocked hours first, then the others, each group by name. */
fun List<App>.limitedFirst(store: Store): List<App> =
    sortedWith(compareBy({ !store.hasRules(it.pkg) }, { it.name.lowercase() }))
