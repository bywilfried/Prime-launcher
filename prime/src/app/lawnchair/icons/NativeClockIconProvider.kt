package app.lawnchair.icons

import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Bundle
import android.os.Looper
import android.util.LruCache
import com.android.launcher3.icons.ClockDrawableWrapper

/**
 * Launcher3's clock metadata can also be declared per activity/alias. Cache both positive
 * and negative responses for the APK version so rebinding drawer cells never repeatedly
 * queries PackageManager. No app-specific package name or permission is necessary.
 */
internal class NativeClockIconProvider(private val context: Context) {
    private data class Key(val component: ComponentName, val uid: Int, val sourceDir: String?)
    private data class Entry(val metadata: Bundle?)
    private val cache = LruCache<Key, Entry>(2048)

    fun load(
        component: ComponentName?,
        activity: ActivityInfo?,
        app: ApplicationInfo,
        dpi: Int,
        mode: Int,
    ): ClockDrawableWrapper? {
        if (mode == ClockDrawableWrapper.MODE_OFF || component == null) return null
        val key = Key(component, app.uid, app.sourceDir)
        val entry = cache.get(key) ?: run {
            // The shared icon cache and Prime shape warmer resolve metadata on their model
            // worker. A cold UI-only preview may use the static icon until then.
            if (Looper.myLooper() == Looper.getMainLooper()) return null
            val metadata = try {
                val info = activity?.takeIf { it.metaData?.containsKey(CLOCK_ICON) == true }
                    ?: context.packageManager.getActivityInfo(component, PackageManager.GET_META_DATA)
                if (info.applicationInfo.sourceDir != app.sourceDir) null
                else info.metaData?.takeIf { it.containsKey(CLOCK_ICON) }
                    ?: info.applicationInfo.metaData?.takeIf { it.containsKey(CLOCK_ICON) }
                    ?: app.metaData?.takeIf { it.containsKey(CLOCK_ICON) }
            } catch (_: PackageManager.NameNotFoundException) {
                null
            } catch (_: SecurityException) {
                null
            }
            Entry(metadata?.let { Bundle(it) }).also { cache.put(key, it) }
        }
        val metadata = entry.metadata ?: return null
        return runCatching {
            val resources = context.packageManager.getResourcesForApplication(app)
            ClockDrawableWrapper.forExtras(metadata, { id ->
                val drawable = resources.getDrawableForDensity(id, dpi, null)
                if (drawable is AdaptiveIconDrawable) {
                    // Android 11 ignores the monochrome XML child during normal inflation.
                    // Load the declared layer using Prime's existing compatibility parser.
                    val mono = ThemedIconCompat.getThemedIcon(resources, id)
                    CustomAdaptiveIconDrawable(drawable.background, drawable.foreground, mono)
                } else drawable
            }, mode)
        }.getOrNull()
    }

    private companion object {
        const val CLOCK_ICON = "com.android.launcher3.LEVEL_PER_TICK_ICON_ROUND"
    }
}
