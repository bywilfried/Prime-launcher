/*
 * Copyright 2021, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.ui.preferences.destinations

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Process
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.TipsAndUpdates
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import app.lawnchair.LawnchairApp
import app.lawnchair.LawnchairLauncher
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.observeAsState
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.firstCached
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.ui.preferences.components.controls.PreferenceCategory
import app.lawnchair.ui.preferences.components.layout.ClickableIcon
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.preferences.components.layout.ProvideDescriptionTextStyle
import app.lawnchair.ui.preferences.navigation.About
import app.lawnchair.ui.preferences.navigation.AppDrawer
import app.lawnchair.ui.preferences.navigation.BackupAndRestore
import app.lawnchair.ui.preferences.navigation.DebugMenu
import app.lawnchair.ui.preferences.navigation.Dock
import app.lawnchair.ui.preferences.navigation.ExperimentalFeatures
import app.lawnchair.ui.preferences.navigation.Folders
import app.lawnchair.ui.preferences.navigation.General
import app.lawnchair.ui.preferences.navigation.Gestures
import app.lawnchair.ui.preferences.navigation.HomeScreen
import app.lawnchair.ui.preferences.navigation.Widgets
import app.lawnchair.ui.preferences.navigation.PreferenceRootRoute
import app.lawnchair.ui.preferences.navigation.Quickstep
import app.lawnchair.ui.preferences.navigation.PrimeDevelopmentOptions
import app.lawnchair.ui.preferences.navigation.PrimeHapticTuning
import app.lawnchair.ui.preferences.navigation.PrimePermissions
import app.lawnchair.ui.preferences.navigation.Search
import app.lawnchair.ui.preferences.navigation.Smartspace
import app.lawnchair.ui.util.addIf
import app.lawnchair.util.isDefaultLauncher
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import com.android.launcher3.util.MSDLPlayerWrapper
import com.google.android.msdl.data.model.MSDLToken

@Composable
fun PreferencesDashboard(
    currentRoute: PreferenceRootRoute,
    onNavigate: (PreferenceRootRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()

    val aboutDescrption = if (prefs.hideVersionInfo.get()) {
        prefs.pseudonymVersion.get()
    } else {
        "${context.getString(R.string.derived_app_name)} ${BuildConfig.VERSION_DISPLAY_NAME}"
    }

    PreferenceLayout(
        label = stringResource(id = R.string.settings),
        modifier = modifier,
        verticalArrangement = Arrangement.Top,
        backArrowVisible = false,

    ) {
        if (!context.isDefaultLauncher()) {
            PreferencesSetDefaultLauncherWarning()
            Spacer(modifier = Modifier.height(8.dp))
        }

        val deckLayout = prefs2.deckLayout.getAdapter()
        PreferenceGroup {
            PreferenceCategory(
                label = stringResource(R.string.general_label),
                description = stringResource(R.string.general_description),
                iconResource = R.drawable.ic_general,
                onNavigate = { onNavigate(General) },
                isSelected = currentRoute is General,
            )

            PreferenceCategory(
                label = stringResource(R.string.home_screen_label),
                description = stringResource(R.string.home_screen_description),
                iconResource = R.drawable.ic_home_screen,
                onNavigate = { onNavigate(HomeScreen) },
                isSelected = currentRoute is HomeScreen,
            )

            PreferenceCategory(
                label = stringResource(R.string.dock_label),
                description = stringResource(R.string.dock_description),
                iconResource = R.drawable.ic_dock,
                onNavigate = { onNavigate(Dock) },
                isSelected = currentRoute is Dock,
            )

            PreferenceCategory(
                label = stringResource(R.string.widgets_settings_label),
                description = stringResource(R.string.widgets_settings_description),
                iconResource = R.drawable.ic_smartspace,
                onNavigate = { onNavigate(Widgets) },
                isSelected = currentRoute is Widgets,
            )

            ExpandAndShrink(
                visible = !deckLayout.state.value,
            ) {
                PreferenceCategory(
                    label = stringResource(R.string.app_drawer_label),
                    description = stringResource(R.string.app_drawer_description),
                    iconResource = R.drawable.ic_apps,
                    onNavigate = { onNavigate(AppDrawer) },
                    isSelected = currentRoute is AppDrawer,
                )
            }

            PreferenceCategory(
                label = stringResource(R.string.search_bar_label),
                description = stringResource(R.string.drawer_search_description),
                iconResource = R.drawable.ic_search,
                onNavigate = { onNavigate(Search()) },
                isSelected = currentRoute is Search,
            )

            PreferenceCategory(
                label = stringResource(R.string.folders_label),
                description = stringResource(R.string.folders_description),
                iconResource = R.drawable.ic_folder,
                onNavigate = { onNavigate(Folders) },
                isSelected = currentRoute is Folders,
            )

            PreferenceCategory(
                label = stringResource(id = R.string.gestures_label),
                description = stringResource(R.string.gestures_description),
                iconResource = R.drawable.ic_gestures,
                onNavigate = { onNavigate(Gestures) },
                isSelected = currentRoute is Gestures,
            )

            PreferenceCategory(
                label = stringResource(R.string.prime_haptic_tuning),
                description = stringResource(R.string.prime_haptic_tuning_description),
                iconResource = R.drawable.ic_haptic_vibration,
                onNavigate = { onNavigate(PrimeHapticTuning) },
                isSelected = currentRoute is PrimeHapticTuning,
            )

            ExpandAndShrink(
                visible = LawnchairApp.isRecentsEnabled || BuildConfig.DEBUG,
            ) {
                PreferenceCategory(
                    label = stringResource(id = R.string.quickstep_label),
                    description = stringResource(id = R.string.quickstep_description),
                    iconResource = R.drawable.ic_quickstep,
                    onNavigate = { onNavigate(Quickstep) },
                    isSelected = currentRoute is Quickstep,
                )
            }

            PreferenceCategory(
                label = stringResource(R.string.prime_permissions_title),
                description = stringResource(R.string.prime_permissions_summary),
                iconResource = R.drawable.ic_lock,
                onNavigate = { onNavigate(PrimePermissions) },
                isSelected = currentRoute is PrimePermissions,
            )

            PreferenceCategory(
                label = stringResource(R.string.backup_and_restore_label),
                description = stringResource(R.string.backup_and_restore_description),
                iconResource = R.drawable.backup_restore,
                onNavigate = { onNavigate(BackupAndRestore) },
                isSelected = currentRoute is BackupAndRestore,
            )

            PreferenceCategory(
                label = stringResource(R.string.experimental_features_label),
                description = stringResource(R.string.internal_description),
                iconResource = R.drawable.ic_experimental_features,
                onNavigate = { onNavigate(ExperimentalFeatures) },
                isSelected = currentRoute is ExperimentalFeatures,
            )

            ExpandAndShrink(visible = prefs2.primeDevelopmentOptionsEnabled.getAdapter().state.value) {
            PreferenceCategory(
                label = stringResource(R.string.prime_development_options),
                description = stringResource(R.string.prime_development_options_description),
                iconResource = R.drawable.ic_general,
                onNavigate = { onNavigate(PrimeDevelopmentOptions) },
                isSelected = currentRoute is PrimeDevelopmentOptions,
            )
            }

            PreferenceCategory(
                label = stringResource(R.string.about_label),
                description = aboutDescrption,
                iconResource = R.drawable.ic_about,
                onNavigate = { onNavigate(About) },
                isSelected = currentRoute is About,
            )
        }
    }
}

@Composable
fun PreferencesSetDefaultLauncherWarning(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val mMSDLPlayerWrapper = MSDLPlayerWrapper.INSTANCE.get(context)
    Surface(
        modifier = modifier.padding(horizontal = 16.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        PreferenceTemplate(
            modifier = Modifier,
            onClick = {
                mMSDLPlayerWrapper.playToken(MSDLToken.TAP_MEDIUM_EMPHASIS)
                Intent(Settings.ACTION_HOME_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .let { context.startActivity(it) }
                (context as? Activity)?.finish()
            },
            title = {
                ProvideDescriptionTextStyle {
                    Text(
                        text = stringResource(id = R.string.set_default_launcher_tip),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            startWidget = {
                Icon(
                    imageVector = Icons.Rounded.TipsAndUpdates,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    contentDescription = null,
                )
            },
        )
    }
}

fun openAppInfo(context: Context) {
    val launcherApps = context.getSystemService<LauncherApps>()
    val componentName = ComponentName(context, LawnchairLauncher::class.java)
    launcherApps?.startAppDetailsActivity(componentName, Process.myUserHandle(), null, null)
}
