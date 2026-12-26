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

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.components.NavigationActionPreference
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import app.lawnchair.ui.preferences.navigation.GeneralIconShape
import com.android.launcher3.R

@Composable
fun FolderPreferences(
    modifier: Modifier = Modifier,
) {
    PreferenceLayout(
        label = stringResource(id = R.string.folders_label),
        backArrowVisible = !LocalIsExpandedScreen.current,
        modifier = modifier,
    ) {
        val context = LocalContext.current
        val prefs = preferenceManager()
        val prefs2 = preferenceManager2()
        val folderIconShapeAdapter = prefs2.folderShape.getAdapter()
        val folderIconShapeSubtitle = iconShapeEntries(context)
            .firstOrNull { it.value == folderIconShapeAdapter.state.value }
            ?.label?.invoke()
            ?: stringResource(id = R.string.custom)
        PreferenceGroup(heading = stringResource(id = R.string.general_label)) {
            ListPreference(
                adapter = prefs2.folderAnimationSpeed.getAdapter(),
                label = stringResource(R.string.prime_folder_animation_speed),
                entries = listOf(
                    ListPreferenceEntry("slow") { stringResource(R.string.prime_folder_animation_slow) },
                    ListPreferenceEntry("normal") { stringResource(R.string.prime_folder_animation_normal) },
                    ListPreferenceEntry("fast") { stringResource(R.string.prime_folder_animation_fast) },
                ),
            )
            val coverEnabled = prefs2.folderCoverMode.getAdapter()
            val art = prefs2.folderCoverArt.getAdapter()
            val style = prefs2.folderCoverStyle.getAdapter()
            val scale = prefs2.folderCoverScale.getAdapter()
            val tint = prefs2.folderCoverTint.getAdapter()
            SwitchPreference(
                adapter = coverEnabled,
                label = stringResource(R.string.prime_folder_cover_mode),
                description = stringResource(R.string.prime_folder_cover_description),
            )
            if (coverEnabled.state.value) {
                FolderCoverArtPreference(art.state.value, null, null, tint.state.value,
                    style.state.value, scale.state.value, onArt = { source, _ -> art.onChange(source) })
                FolderCoverStylePreference(style.state.value, onChange = { style.onChange(it) })
                SliderPreference(
                    label = stringResource(R.string.prime_cover_size), adapter = scale,
                    valueRange = 0.35f..1f, step = 0.05f, showAsPercentage = true,
                )
                if (art.state.value.startsWith("symbol:")) FolderCoverTintPreference(tint.state.value,
                    onChange = { tint.onChange(it) })
            }
            NavigationActionPreference(
                label = stringResource(id = R.string.folder_shape_label),
                destination = GeneralIconShape(ShapeRoute.FOLDER_SHAPE),
                subtitle = folderIconShapeSubtitle,
                endWidget = {
                    IconShapePreview(iconShape = folderIconShapeAdapter.state.value)
                },
            )
            SliderPreference(
                label = stringResource(id = R.string.folder_preview_bg_opacity_label),
                adapter = prefs2.folderPreviewBackgroundOpacity.getAdapter(),
                step = 0.1F,
                valueRange = 0F..1F,
                showAsPercentage = true,
            )
            SliderPreference(
                label = stringResource(id = R.string.folder_bg_opacity_label),
                adapter = prefs2.folderBackgroundOpacity.getAdapter(),
                step = 0.1F,
                valueRange = 0F..1F,
                showAsPercentage = true,
            )
        }
        PreferenceGroup(heading = stringResource(id = R.string.grid)) {
            SliderPreference(
                label = stringResource(id = R.string.max_folder_columns),
                adapter = prefs2.folderColumns.getAdapter(),
                step = 1,
                valueRange = 2..5,
            )
            SliderPreference(
                label = stringResource(id = R.string.max_folder_rows),
                adapter = prefs.folderRows.getAdapter(),
                step = 1,
                valueRange = 2..5,
            )
        }

        val homeScreenLabelsAdapter = prefs2.showIconLabelsOnHomeScreenFolder.getAdapter()
        PreferenceGroup(heading = stringResource(id = R.string.icons)) {
            SwitchPreference(
                adapter = homeScreenLabelsAdapter,
                label = stringResource(id = R.string.show_labels),
            )
            ExpandAndShrink(visible = homeScreenLabelsAdapter.state.value) {
                SliderPreference(
                    label = stringResource(id = R.string.label_size),
                    adapter = prefs2.homeIconLabelFolderSizeFactor.getAdapter(),
                    step = 0.1f,
                    valueRange = 0.5F..1.5F,
                    showAsPercentage = true,
                )
            }
        }
    }
}
