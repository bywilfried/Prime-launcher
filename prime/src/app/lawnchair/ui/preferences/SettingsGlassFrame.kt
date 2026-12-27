package app.lawnchair.ui.preferences

import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lawnchair.blur.GlassBlurConfig
import app.lawnchair.blur.GlassSurface
import app.lawnchair.blur.glassTexture
import app.lawnchair.blur.rememberGlassConfig
import app.lawnchair.theme.ThemeColorRole
import app.lawnchair.theme.ThemeColors
import app.lawnchair.theme.ThemeProfile
import app.lawnchair.theme.blur.HomeBackdrop
import app.lawnchair.theme.effectiveThemeVariant
import app.lawnchair.util.FileAccessManager
import app.lawnchair.util.FileAccessState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Scoped to the settings activity: no Material colour or modifier changes leak into the launcher. */
internal val LocalSettingsGlass = staticCompositionLocalOf<GlassBlurConfig?> { null }

@Composable
internal fun settingsGlassPageColor(color: Color): Color =
    if (LocalSettingsGlass.current != null) Color.Transparent else color

@Composable
internal fun settingsGlassLayer(color: Color): Color {
    val glass = LocalSettingsGlass.current ?: return color
    return color.copy(alpha = minOf(color.alpha, glass.maxOpacity))
}

@Composable
internal fun settingsGlassRim(modifier: Modifier, shape: Shape): Modifier {
    val glass = LocalSettingsGlass.current ?: return modifier
    return if (glass.liquidGlass && glass.rimIntensity > 0f) {
        modifier.border(0.75.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f * glass.rimIntensity), shape)
    } else modifier
}

/** Keep text in floating windows readable; their own windows cannot sample Compose page content
 * on Android 11. The wallpaper is blurred once, not separately behind every settings item. */
private fun modalColor(color: Color, glass: GlassBlurConfig): Color =
    color.copy(alpha = minOf(color.alpha, maxOf(0.88f, glass.maxOpacity)))

@Composable
internal fun settingsDropdownColor(): Color =
    if (LocalSettingsGlass.current != null) MaterialTheme.colorScheme.surfaceContainerHigh
    else MaterialTheme.colorScheme.surfaceContainer

@Composable
internal fun SettingsGlassFrame(content: @Composable () -> Unit) {
    val requested = rememberGlassConfig(GlassSurface.SETTINGS)
    val context = LocalContext.current
    val app = context.applicationContext
    val power = remember(app) { app.getSystemService(PowerManager::class.java) }
    var powerSave by remember(power) { mutableStateOf(power?.isPowerSaveMode == true) }
    var wallpaperRevision by remember { mutableIntStateOf(0) }
    val wallpaper = remember(app) { WallpaperManager.getInstance(app) }
    val access = remember(app) { FileAccessManager.getInstance(app) }
    val permission by access.wallpaperAccessState.collectAsStateWithLifecycle()
    val enabled = requested != null
    LifecycleResumeEffect(enabled) {
        if (enabled) {
            access.refresh()
            powerSave = power?.isPowerSaveMode == true
        }
        onPauseOrDispose { }
    }
    DisposableEffect(enabled, wallpaper, power) {
        if (!enabled) {
            onDispose { }
        } else {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    powerSave = power?.isPowerSaveMode == true
                }
            }
            val colorsListener = WallpaperManager.OnColorsChangedListener { _, which ->
                if (which and WallpaperManager.FLAG_SYSTEM != 0) wallpaperRevision++
            }
            val receiverRegistered = runCatching {
                ContextCompat.registerReceiver(app, receiver,
                    IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
            }.isSuccess
            val colorsRegistered = runCatching {
                wallpaper.addOnColorsChangedListener(colorsListener, Handler(Looper.getMainLooper()))
            }.isSuccess
            onDispose {
                if (receiverRegistered) runCatching { app.unregisterReceiver(receiver) }
                if (colorsRegistered) runCatching { wallpaper.removeOnColorsChangedListener(colorsListener) }
            }
        }
    }

    val glass = requested.takeUnless { powerSave }
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current.density
    val width = (configuration.screenWidthDp * density).toInt().coerceAtLeast(1)
    val height = (configuration.screenHeightDp * density).toInt().coerceAtLeast(1)
    val radius = glass?.radiusDp
    val blurred by produceState<Bitmap?>(null, radius, width, height, density, wallpaperRevision, permission) {
        value = null
        if (radius != null && permission == FileAccessState.Full) {
            // Debounce the radius slider. No wallpaper access or image processing on the UI thread.
            delay(120)
            value = withContext(Dispatchers.IO) {
                runCatching { HomeBackdrop.renderSettingsWallpaper(app, width, height, radius * density) }.getOrNull()
            }
        }
    }

    val scheme = MaterialTheme.colorScheme
    val semanticPageColor = Color(ThemeColors.resolve(
        context, ThemeProfile.current(context), ThemeColorRole.GLOBAL_SETTINGS_BACKGROUND,
        context.effectiveThemeVariant(),
    ))
    // Only the modal/container tones are locally adjusted. Accent, label, slider and switch colours
    // are unchanged. Page/card transparency is applied separately to semantic theme colours.
    val localScheme = if (glass == null) scheme else scheme.copy(
        surfaceContainerLow = modalColor(scheme.surfaceContainerLow, glass),
        surfaceContainerHigh = modalColor(scheme.surfaceContainerHigh, glass),
        surfaceContainerHighest = modalColor(scheme.surfaceContainerHighest, glass),
    )

    Box(Modifier.fillMaxSize()) {
        if (glass != null) {
            val image = blurred.takeIf { permission == FileAccessState.Full }
            Box(Modifier.matchParentSize().background(semanticPageColor.copy(alpha = 1f))) {
                if (image != null) {
                    Image(
                        bitmap = remember(image) { image.asImageBitmap() },
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                    // Keep a minimum theme scrim for readable labels even on extreme wallpapers.
                    Box(Modifier.matchParentSize().background(
                        semanticPageColor.copy(alpha = maxOf(0.75f, glass.maxOpacity)),
                    ))
                } else {
                    // A live/unreadable wallpaper must not leave the UI transparent or empty.
                    // Use a restrained theme-derived backdrop without inventing wallpaper pixels.
                    Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(
                        scheme.primary.copy(alpha = 0.15f), Color.Transparent,
                        scheme.tertiary.copy(alpha = 0.10f),
                    ))))
                }
                Box(Modifier.matchParentSize().glassTexture(glass.textureIntensity))
            }
        }
        CompositionLocalProvider(LocalSettingsGlass provides glass) {
            MaterialExpressiveTheme(
                colorScheme = localScheme,
                typography = MaterialTheme.typography,
                shapes = MaterialTheme.shapes,
                motionScheme = MotionScheme.expressive(),
                content = content,
            )
        }
    }
}

/** Fixed glass controls must not reveal sharp scrolling labels through their backgrounds. */
@Composable
internal fun SettingsGlassScaffoldContent(
    padding: PaddingValues,
    content: @Composable (PaddingValues) -> Unit,
) {
    val glass = LocalSettingsGlass.current != null
    val direction = LocalLayoutDirection.current
    val modifier = if (glass) {
        Modifier.fillMaxSize().padding(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()).clipToBounds()
    } else Modifier
    val innerPadding = if (glass) PaddingValues(
        start = padding.calculateStartPadding(direction),
        end = padding.calculateEndPadding(direction),
    ) else padding
    Box(modifier, propagateMinConstraints = true) { content(innerPadding) }
}
