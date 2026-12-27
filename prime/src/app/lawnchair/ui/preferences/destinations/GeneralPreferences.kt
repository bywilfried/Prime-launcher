/*
 * Copyright 2022, Lawnchair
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lawnchair.data.iconoverride.IconOverrideRepository
import app.lawnchair.util.collectAsStateBlocking
import kotlinx.coroutines.launch
import app.lawnchair.preferences.PreferenceAdapter
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.asState
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.theme.ThemeColorRole
import app.lawnchair.theme.ThemeColorOverrides
import app.lawnchair.theme.ThemeColors
import app.lawnchair.theme.ThemeProfile
import app.lawnchair.theme.effectiveThemeVariant
import app.lawnchair.ui.preferences.navigation.ThemeColorSelection
import app.lawnchair.theme.color.ColorOption
import app.lawnchair.theme.color.ColorStyle
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.LocalPreferenceInteractor
import app.lawnchair.ui.preferences.components.FontPreference
import app.lawnchair.ui.preferences.components.NavigationActionPreference
import app.lawnchair.ui.preferences.components.NotificationDotsPreference
import app.lawnchair.ui.preferences.components.PrimeVisualStylePreference
import app.lawnchair.ui.preferences.components.ThemePreference
import app.lawnchair.ui.preferences.components.colorpreference.ColorContrastWarning
import app.lawnchair.ui.preferences.components.colorpreference.ColorPreference
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.controls.WarningPreference
import app.lawnchair.ui.preferences.components.layout.ExpandAndShrink
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import app.lawnchair.ui.preferences.components.notificationDotsEnabled
import app.lawnchair.ui.preferences.components.notificationServiceEnabled
import app.lawnchair.ui.preferences.navigation.GeneralIconPack
import app.lawnchair.ui.preferences.navigation.GeneralIconShape
import app.lawnchair.ui.preferences.navigation.ThemeCustomization
import com.android.launcher3.R
import com.android.launcher3.Utilities

@Composable
fun GeneralPreferences(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val overrideRepo = remember(context) { IconOverrideRepository.INSTANCE.get(context) }
    val customIconsCount by remember(overrideRepo) { overrideRepo.observeCount() }.collectAsStateBlocking()
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    val navController = app.lawnchair.ui.preferences.LocalNavController.current
    val iconPacks by LocalPreferenceInteractor.current.iconPacks.collectAsStateWithLifecycle()
    val themedIconsAdapter = prefs.themedIcons.getAdapter()
    val drawerThemedIconsAdapter = prefs.drawerThemedIcons.getAdapter()
    val iconShapeAdapter = prefs2.iconShape.getAdapter()

    val currentIconPackName = iconPacks
        .find { it.packageName == preferenceManager().iconPackPackage.get() }
        ?.name
    val themedIconsEnabled = ThemedIconsState.getForSettings(
        themedIcons = themedIconsAdapter.state.value,
        drawerThemedIcons = drawerThemedIconsAdapter.state.value,
    ) != ThemedIconsState.Off
    val iconStyleSubtitle = if (currentIconPackName != null && themedIconsEnabled) {
        stringResource(
            id = R.string.x_and_y,
            currentIconPackName,
            stringResource(id = R.string.themed_icon_title),
        )
    } else {
        currentIconPackName
    }
    val iconShapeSubtitle = shapeSelectionLabel(prefs2.iconShapeSelection.getAdapter().state.value)

    PreferenceLayout(
        backArrowVisible = !LocalIsExpandedScreen.current,
        label = stringResource(id = R.string.general_label),
        modifier = modifier,
    ) {
        PreferenceGroup {
            NavigationActionPreference(
                label = stringResource(R.string.prime_permissions_title),
                subtitle = stringResource(R.string.prime_permissions_summary),
                destination = app.lawnchair.ui.preferences.navigation.PrimePermissions,
            )
        }
        PreferenceGroup {
            SwitchPreference(
                adapter = prefs.allowRotation.getAdapter(),
                label = stringResource(id = R.string.home_screen_rotation_label),
                description = stringResource(id = R.string.home_screen_rotation_description),
            )
        }
        PreferenceGroup {
            SwitchPreference(
                adapter = prefs2.hideSelfApp.getAdapter(),
                label = stringResource(R.string.prime_hide_self_app),
                description = stringResource(R.string.prime_hide_self_app_description),
            )
        }
        // Keep the font section visible even when experimental font selection is off.
        // This switch shares the exact preference with Experimental Features.
        PreferenceGroup(heading = stringResource(R.string.prime_font_experimental_section)) {
            SwitchPreference(
                adapter = prefs2.enableFontSelection.getAdapter(),
                label = stringResource(R.string.font_picker_label),
                description = stringResource(R.string.font_picker_description),
            )
            ExpandAndShrink(visible = prefs2.enableFontSelection.asState().value) {
                androidx.compose.foundation.layout.Column {
                FontPreference(
                    fontPref = prefs.fontWorkspace,
                    label = stringResource(R.string.fontWorkspace),
                )
                FontPreference(
                    fontPref = prefs.fontHeading,
                    label = stringResource(R.string.fontHeading),
                )
                FontPreference(
                    fontPref = prefs.fontHeadingMedium,
                    label = stringResource(R.string.fontHeadingMedium),
                )
                FontPreference(
                    fontPref = prefs.fontBody,
                    label = stringResource(R.string.fontBody),
                )
                FontPreference(
                    fontPref = prefs.fontBodyMedium,
                    label = stringResource(R.string.fontBodyMedium),
                )
                }
            }
        }
        val wrapAdaptiveIcons = prefs.wrapAdaptiveIcons.getAdapter()
        val transparentIconBackground = prefs.transparentIconBackground.getAdapter()

        PreferenceGroup(
            modifier = Modifier,
            heading = stringResource(id = R.string.icons),
        ) {
            NavigationActionPreference(
                label = stringResource(id = R.string.icon_style_label),
                destination = GeneralIconPack,
                subtitle = iconStyleSubtitle,
            )
            ExpandAndShrink(visible = themedIconsEnabled) {
                SwitchPreference(
                    adapter = transparentIconBackground,
                    label = stringResource(id = R.string.transparent_background_icons_label),
                    description = stringResource(id = R.string.transparent_background_icons_description),
                )
            }
            NavigationActionPreference(
                label = stringResource(id = R.string.icon_shape_label),
                destination = GeneralIconShape(ShapeRoute.APP_SHAPE),
                subtitle = iconShapeSubtitle,
                endWidget = {
                    IconShapePreview(iconShape = iconShapeAdapter.state.value)
                },
            )
            SwitchPreference(
                adapter = wrapAdaptiveIcons,
                label = stringResource(id = R.string.auto_adaptive_icons_label),
                description = stringResource(id = R.string.auto_adaptive_icons_description),
            )
            ExpandAndShrink(visible = wrapAdaptiveIcons.state.value) {
                SwitchPreference(
                    adapter = prefs.smartLegacyIcons.getAdapter(),
                    label = stringResource(R.string.prime_smart_legacy_icons),
                    description = stringResource(R.string.prime_smart_legacy_icons_description),
                )
            }
            SwitchPreference(
                adapter = prefs.shadowBGIcons.getAdapter(),
                label = stringResource(id = R.string.shadow_bg_icons_label),
            )
            ExpandAndShrink(visible = wrapAdaptiveIcons.state.value && !transparentIconBackground.state.value) {
                Column {
                    SliderPreference(
                        label = stringResource(id = R.string.prime_icon_background_brightness),
                        adapter = prefs.coloredBackgroundLightness.getAdapter(),
                        valueRange = 0F..1F,
                        step = 0.1f,
                        showAsPercentage = true,
                    )
                    Text(
                        text = stringResource(id = R.string.prime_icon_background_brightness_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
            }
            if (customIconsCount > 0) {
                ClickablePreference(
                    label = stringResource(id = R.string.reset_custom_icons),
                    subtitle = stringResource(id = R.string.reset_custom_icons_description),
                    confirmationText = stringResource(id = R.string.reset_custom_icons_confirmation),
                    onClick = { scope.launch { overrideRepo.deleteAll() } },
                )
            }
        }

        val accentColorAdapter = prefs2.accentColor.getAdapter()
        val showColorStyle = !(Utilities.ATLEAST_S && accentColorAdapter.state.value == ColorOption.SystemAccent) ||
            !Utilities.ATLEAST_S

        PreferenceGroup(heading = stringResource(id = R.string.colors)) {
            ThemePreference()
            ColorPreference(
                label = "Palette de couleurs",
                selectedColor = accentColorAdapter.state.value,
                description = "Couleur source utilisée pour générer la palette du thème.",
                onClick = { navController.navigate(app.lawnchair.ui.preferences.navigation.ColorSelection(prefs2.accentColor.key.name)) },
            )
            ExpandAndShrink(visible = showColorStyle) {
                ColorStylePreference(prefs2.colorStyle.getAdapter())
            }
            NavigationActionPreference(
                label = "Personnalisation",
                destination = ThemeCustomization(),
                subtitle = "Modifier les couleurs du thème sélectionné",
            )
        }
        PreferenceGroup(heading = stringResource(R.string.prime_visual_style_section)) {
            PrimeVisualStylePreference()
            NavigationActionPreference(
                label = stringResource(R.string.prime_glass_configure),
                destination = app.lawnchair.ui.preferences.navigation.PrimeGlass,
                subtitle = stringResource(R.string.prime_glass_summary),
            )
        }

        val notificationEnabled by remember { notificationDotsEnabled(context) }.collectAsStateWithLifecycle(initialValue = false)
        val serviceEnabled = notificationServiceEnabled()
        val showNotificationCountAdapter = prefs2.showNotificationCount.getAdapter()
        val showNotificationCount = showNotificationCountAdapter.state.value
        val dotColor = prefs2.notificationDotColor.asState().value
        val dotTextColor = prefs2.notificationDotTextColor.asState().value

        PreferenceGroup(heading = stringResource(id = R.string.notification_dots)) {
            NotificationDotsPreference(enabled = notificationEnabled, serviceEnabled = serviceEnabled)
            val canDisplayNotificationDot = notificationEnabled && serviceEnabled
            ExpandAndShrink(visible = canDisplayNotificationDot) {
                val profile = ThemeProfile.current(context)
                val variant = context.effectiveThemeVariant()
                val role = ThemeColorRole.GLOBAL_NOTIFICATION_DOT
                val override = ThemeColorOverrides(context).get(profile, variant, role)
                ColorPreference(
                    label = stringResource(id = R.string.notification_dots_color),
                    selectedColor = override,
                    previewColor = ColorOption.CustomColor(
                        app.lawnchair.theme.NotificationDotThemeColors.resolve(context, role, dotColor)
                            .takeIf { it != 0 } ?: ThemeColors.official(context, profile, role, variant),
                    ),
                    description = if (override == ColorOption.Default) "Valeur du thème" else override.colorPreferenceEntry.label(),
                    iconColorPreview = override == ColorOption.IconColor || (override == ColorOption.Default && dotColor == ColorOption.IconColor),
                    onClick = { navController.navigate(ThemeColorSelection(role.id, variant.name)) },
                )
            }
            ExpandAndShrink(visible = canDisplayNotificationDot) {
                SwitchPreference(
                    adapter = showNotificationCountAdapter,
                    label = stringResource(id = R.string.show_notification_count),
                )
            }
            ExpandAndShrink(visible = canDisplayNotificationDot && showNotificationCount) {
                val profile = ThemeProfile.current(context)
                val variant = context.effectiveThemeVariant()
                val role = ThemeColorRole.GLOBAL_NOTIFICATION_DOT_TEXT
                val override = ThemeColorOverrides(context).get(profile, variant, role)
                ColorPreference(
                    label = stringResource(id = R.string.notification_dots_text_color),
                    selectedColor = override,
                    previewColor = ColorOption.CustomColor(
                        app.lawnchair.theme.NotificationDotThemeColors.resolve(context, role, dotTextColor)
                            .takeIf { it != 0 } ?: ThemeColors.official(context, profile, role, variant),
                    ),
                    description = if (override == ColorOption.Default) "Valeur du thème" else override.colorPreferenceEntry.label(),
                    automaticContrastPreview = override == ColorOption.AutomaticBlackWhite || (override == ColorOption.Default && dotTextColor == ColorOption.Default),
                    dynamicContrastPreview = override == ColorOption.AdaptiveThemeText,
                    onClick = { navController.navigate(ThemeColorSelection(role.id, variant.name)) },
                )
            }
            ExpandAndShrink(visible = canDisplayNotificationDot && showNotificationCount) {
                val profile = ThemeProfile.current(context)
                val variant = context.effectiveThemeVariant()
                val dotOverride = ThemeColorOverrides(context).get(profile, variant, ThemeColorRole.GLOBAL_NOTIFICATION_DOT)
                val textOverride = ThemeColorOverrides(context).get(profile, variant, ThemeColorRole.GLOBAL_NOTIFICATION_DOT_TEXT)
                NotificationDotColorContrastWarnings(
                    dotColor = if (dotOverride == ColorOption.Default) dotColor else dotOverride,
                    dotTextColor = if (textOverride == ColorOption.Default) dotTextColor else textOverride,
                )
            }
        }
    }
}

@Composable
private fun ColorStylePreference(
    adapter: PreferenceAdapter<ColorStyle>,
    modifier: Modifier = Modifier,
) {
    val entries = remember {
        ColorStyle.values().map { mode ->
            ListPreferenceEntry(
                value = mode,
                label = { stringResource(id = mode.nameResourceId) },
            )
        }
    }

    ListPreference(
        adapter = adapter,
        entries = entries,
        label = stringResource(id = R.string.color_style_label),
        modifier = modifier,
    )
}

@Composable
private fun NotificationDotColorContrastWarnings(
    dotColor: ColorOption,
    dotTextColor: ColorOption,
    modifier: Modifier = Modifier,
) {
    val dotColorIsDynamic = when (dotColor) {
        is ColorOption.SystemAccent,
        is ColorOption.WallpaperPrimary,
        is ColorOption.Default,
        -> true

        else -> false
    }

    if (dotColorIsDynamic && dotTextColor !is ColorOption.Default) {
        WarningPreference(
            text = stringResource(id = R.string.notification_dots_color_contrast_warning_sometimes),
            modifier = modifier,
        )
    } else {
        ColorContrastWarning(
            foregroundColor = dotTextColor,
            backgroundColor = dotColor,
            text = stringResource(id = R.string.notification_dots_color_contrast_warning_always),
            modifier = modifier,
        )
    }
}
