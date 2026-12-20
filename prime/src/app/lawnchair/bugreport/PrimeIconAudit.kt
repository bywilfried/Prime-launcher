package app.lawnchair.bugreport

import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import app.lawnchair.icons.shape.IconShape
import com.android.launcher3.LauncherAppState
import com.android.launcher3.icons.LauncherIcons

/** Explicit, local, read-only audit of a user-selected set of app icons. */
object PrimeIconAudit {
    fun inspect(context: Context, query: String, shape: IconShape): String = buildString {
        val terms = query.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        val apps = launcherApps?.getActivityList(null, Process.myUserHandle()).orEmpty()
            .filter { app ->
                terms.any { term ->
                    app.label.toString().contains(term, ignoreCase = true) ||
                        app.componentName.packageName.contains(term, ignoreCase = true)
                }
            }
        appendLine("Prime smart icon audit | Android ${Build.VERSION.SDK_INT} | shape=${shape.key}")
        appendLine("Matches: ${apps.size}")
        if (apps.isEmpty()) return@buildString
        val pm = context.packageManager
        val provider = LauncherAppState.getInstance(context).iconProvider
        LauncherIcons.obtain(context).use { factory ->
            val dpi = factory.fullResIconDpi
            appendLine("DPI: $dpi (display=${context.resources.displayMetrics.densityDpi}, maximum 20 matches)")
            appendLine("Smart icon cache version: ${LauncherIcons.SMART_ICON_CACHE_VERSION}")
            for (app in apps.take(20)) {
                appendLine()
                appendLine("=== ${app.label} | ${app.componentName.flattenToShortString()} ===")
                fun source(name: String, load: () -> Drawable?) {
                    appendLine("-- $name --")
                    runCatching {
                        val icon = load()
                        if (icon == null) appendLine("no drawable")
                        else append(factory.inspectSmartIcon(icon, shape, app.user))
                    }.onFailure { appendLine("error: ${it.javaClass.simpleName}: ${it.message}") }
                }
                // Compare both paths: the system icon picker uses LauncherActivityInfo.getIcon,
                // while the actual drawer/cache resolves the component through IconProvider.
                source("Drawer provider") {
                    provider.getIcon(pm.getActivityInfo(app.componentName, 0), dpi)
                }
                source("System icon picker") { app.getIcon(dpi) }
                source("Application icon") { pm.getApplicationIcon(app.componentName.packageName) }
            }
        }
    }
}
