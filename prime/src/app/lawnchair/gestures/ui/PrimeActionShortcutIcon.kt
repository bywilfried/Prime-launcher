package app.lawnchair.gestures.ui

import android.content.Context
import android.content.pm.LauncherApps
import android.os.UserHandle
import app.lawnchair.gestures.config.GestureHandlerConfig
import app.lawnchair.gestures.handlers.OpenAppTarget
import app.lawnchair.icons.shape.IconShape
import com.android.launcher3.icons.BitmapInfo
import com.android.launcher3.icons.LauncherIcons

/** Shared source and rendering path for Prime Actions that invoke app-provided shortcuts. */
object PrimeActionShortcutIcon {
    @JvmStatic
    fun appliesTo(config: GestureHandlerConfig): Boolean =
        config is GestureHandlerConfig.OpenApp && config.target is OpenAppTarget.Shortcut

    @JvmStatic
    fun render(context: Context, config: GestureHandlerConfig, user: UserHandle, shape: IconShape?): BitmapInfo? {
        val target = (config as? GestureHandlerConfig.OpenApp)?.target as? OpenAppTarget.Shortcut
            ?: return null
        return runCatching {
            val launcherApps = context.getSystemService(LauncherApps::class.java) ?: return@runCatching null
            val shortcut = launcherApps.getShortcuts(
                LauncherApps.ShortcutQuery().apply {
                    setPackage(target.packageName)
                    setShortcutIds(listOf(target.id))
                    setQueryFlags(
                        LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                            LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                            LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED,
                    )
                },
                target.user,
            )?.firstOrNull() ?: return@runCatching null
            val drawable = launcherApps.getShortcutIconDrawable(
                shortcut, context.resources.displayMetrics.densityDpi,
            ) ?: return@runCatching null
            LauncherIcons.obtain(context).use { icons ->
                icons.createPrimeActionShortcutBitmap(drawable, user, shape)
            }
        }.getOrNull()
    }
}
