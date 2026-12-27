package app.lawnchair.ui.preferences.destinations

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.components.WallpaperAccessPermissionDialog
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import app.lawnchair.util.FileAccessManager
import app.lawnchair.util.FileAccessState
import com.android.launcher3.R

@Composable
fun PrimeGlassPreferences(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = preferenceManager()
    val access = remember(context) { FileAccessManager.getInstance(context) }
    val wallpaperAccess by access.wallpaperAccessState.collectAsStateWithLifecycle()
    val allFilesAccess by access.allFilesAccessState.collectAsStateWithLifecycle()
    val master = prefs.primeGlassEnabled.getAdapter().state.value
    val liquid = prefs.primeGlassLiquid.getAdapter().state.value
    var showPermission by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        access.refresh()
        onPauseOrDispose { }
    }
    PreferenceLayout(
        label = stringResource(R.string.prime_glass_title),
        backArrowVisible = !LocalIsExpandedScreen.current,
        modifier = modifier,
    ) {
        if (wallpaperAccess != FileAccessState.Full) {
            PreferenceGroup {
                ClickablePreference(
                    label = stringResource(R.string.prime_glass_permission),
                    subtitle = stringResource(R.string.prime_glass_permission_summary),
                    onClick = { showPermission = true },
                )
            }
        }
        PreferenceGroup(heading = stringResource(R.string.prime_glass_surfaces)) {
            SwitchPreference(
                adapter = prefs.primeGlassDock.getAdapter(),
                label = stringResource(R.string.prime_glass_dock),
                description = stringResource(R.string.prime_glass_dock_summary),
            )
            SwitchPreference(
                adapter = prefs.primeGlassFolderPreview.getAdapter(),
                label = stringResource(R.string.prime_glass_folders),
            )
            SwitchPreference(adapter = prefs.primeGlassOpenFolders.getAdapter(),
                label = stringResource(R.string.prime_glass_open_folders))
            SwitchPreference(adapter = prefs.primeGlassDrawer.getAdapter(),
                label = stringResource(R.string.prime_glass_drawer))
            SwitchPreference(adapter = prefs.primeGlassSearch.getAdapter(),
                label = stringResource(R.string.prime_glass_search))
            SwitchPreference(adapter = prefs.primeGlassPopups.getAdapter(),
                label = stringResource(R.string.prime_glass_popups))
            SwitchPreference(adapter = prefs.primeGlassWidgetPicker.getAdapter(),
                label = stringResource(R.string.prime_glass_widget_picker))
            SwitchPreference(
                adapter = prefs.primeGlassSettings.getAdapter(),
                label = stringResource(R.string.prime_glass_settings),
                description = stringResource(R.string.prime_glass_settings_summary),
            )
            SwitchPreference(adapter = prefs.primeGlassSheets.getAdapter(),
                label = stringResource(R.string.prime_glass_sheets))
            SwitchPreference(adapter = prefs.primeGlassWallpaper.getAdapter(),
                label = stringResource(R.string.prime_glass_wallpaper))
        }
        PreferenceGroup(heading = stringResource(R.string.prime_glass_style)) {
            SliderPreference(
                label = stringResource(R.string.prime_glass_texture),
                adapter = prefs.primeGlassTexture.getAdapter(),
                valueRange = 0..40, step = 5, showUnit = "%",
            )
            SliderPreference(
                label = stringResource(R.string.prime_glass_radius),
                adapter = prefs.primeGlassRadius.getAdapter(),
                valueRange = 4..48,
                step = 4,
                showUnit = "dp",
            )
            SliderPreference(
                label = stringResource(R.string.prime_glass_tint),
                adapter = prefs.primeGlassTint.getAdapter(),
                valueRange = 10..90,
                step = 5,
                showUnit = "%",
            )
        }
        if (master && liquid) {
            PreferenceGroup(heading = stringResource(R.string.prime_glass_liquid)) {
                SliderPreference(
                    label = stringResource(R.string.prime_glass_reflections),
                    adapter = prefs.primeGlassReflections.getAdapter(),
                    valueRange = 0..100, step = 5, showUnit = "%",
                )
                SliderPreference(
                    label = stringResource(R.string.prime_glass_rim),
                    adapter = prefs.primeGlassRim.getAdapter(),
                    valueRange = 0..100, step = 5, showUnit = "%",
                )
                SliderPreference(
                    label = stringResource(R.string.prime_glass_depth),
                    adapter = prefs.primeGlassDepth.getAdapter(),
                    valueRange = 0..100, step = 5, showUnit = "%",
                )
            }
        }
    }
    if (showPermission) {
        WallpaperAccessPermissionDialog(
            managedFilesChecked = allFilesAccess != FileAccessState.Denied,
            onDismiss = { showPermission = false },
            onPermissionRequest = { access.refresh() },
        )
    }
}
