package app.lawnchair.ui.preferences.components.search

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.ui.unit.dp
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.prime.search.PrimeSearchResultPreferences
import app.lawnchair.prime.search.PrimeSearchPermissions
import kotlin.math.roundToInt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.not
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.search.algorithms.LawnchairSearchAlgorithm
import app.lawnchair.search.algorithms.engine.provider.web.CustomWebSearchProvider
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.components.HiddenAppsInSearchPreference
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import app.lawnchair.ui.preferences.components.controls.MainSwitchPreference
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import app.lawnchair.ui.preferences.components.controls.TwoTargetSwitchPreference
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.navigation.SearchProviderPreference
import app.lawnchair.util.FileAccessManager
import com.android.launcher3.R
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState

@Composable
fun DrawerSearchPreference(
    modifier: Modifier = Modifier,
) {
    val prefs = preferenceManager()
    val prefs2 = preferenceManager2()
    val context = LocalContext.current

    val showDrawerSearchBar = !prefs2.hideAppDrawerSearchBar.getAdapter()
    val hiddenApps = prefs2.hiddenApps.getAdapter().state.value

    MainSwitchPreference(
        adapter = showDrawerSearchBar,
        label = stringResource(id = R.string.show_app_search_bar),
        modifier = modifier,
    ) {
        PreferenceGroup(heading = stringResource(R.string.general_label)) {
            if (hiddenApps.isNotEmpty()) {
                HiddenAppsInSearchPreference()
            }
            PrivateSpaceSearchPreference()
            SwitchPreference(
                adapter = prefs2.autoShowKeyboardInDrawer.getAdapter(),
                label = stringResource(id = R.string.pref_search_auto_show_keyboard),
            )
            SearchProvider(
                context = context,
            )
            SwitchPreference(
                label = stringResource(R.string.allapps_match_qsb_style_label),
                description = stringResource(R.string.allapps_match_qsb_style_description),
                adapter = prefs2.matchHotseatQsbStyle.getAdapter(),
            )
        }

        DrawerAdvancedSearchPreferences()


    }
}

@Composable
private fun ASISearchSettings(prefs: PreferenceManager) {
    SwitchPreference(
        adapter = prefs.searchResultShortcuts.getAdapter(),
        label = stringResource(id = R.string.search_pref_result_shortcuts_title),
    )
    SwitchPreference(
        adapter = prefs.searchResultPeople.getAdapter(),
        label = stringResource(id = R.string.search_pref_result_people_title),
    )
    SwitchPreference(
        adapter = prefs.searchResultPixelTips.getAdapter(),
        label = stringResource(id = R.string.search_pref_result_tips_title),
    )
    SwitchPreference(
        adapter = prefs.searchResultSettings.getAdapter(),
        label = stringResource(id = R.string.search_pref_result_settings_title),
    )
}

@Composable
private fun SearchProvider(
    context: Context,
) {
    val searchAlgorithmEntries = remember {
        sequenceOf(
            ListPreferenceEntry(LawnchairSearchAlgorithm.APP_SEARCH) { stringResource(R.string.search_algorithm_app_search) },
            ListPreferenceEntry(LawnchairSearchAlgorithm.LOCAL_SEARCH) { stringResource(R.string.search_algorithm_global_search_on_device) },
            ListPreferenceEntry(LawnchairSearchAlgorithm.ASI_SEARCH) { stringResource(R.string.search_algorithm_global_search_via_asi) },
        ).filter {
            when (it.value) {
                LawnchairSearchAlgorithm.ASI_SEARCH -> LawnchairSearchAlgorithm.isASISearchEnabled(
                    context,
                )

                else -> true
            }
        }.toList()
    }

    ListPreference(
        adapter = preferenceManager2().searchAlgorithm.getAdapter(),
        entries = searchAlgorithmEntries,
        label = stringResource(R.string.app_search_algorithm),
    )
}

@OptIn(ExperimentalPermissionsApi::class)
@Composable
private fun LocalSearchSettings(
    prefs: PreferenceManager,
    prefs2: PreferenceManager2,
    context: Context,
) {
    val navController = LocalNavController.current
    val webSuggestionProvider =
        stringResource(prefs2.webSuggestionProvider.getAdapter().state.value.label)

    TwoTargetSwitchPreference(
        adapter = prefs.searchResultStartPageSuggestion.getAdapter(),
        label = stringResource(id = R.string.search_pref_result_web_title),
        description = if (webSuggestionProvider == stringResource(CustomWebSearchProvider.label)) {
            webSuggestionProvider
        } else {
            stringResource(
                id = R.string.search_pref_result_web_provider_description,
                webSuggestionProvider,
            )
        },
        onClick = {
            navController.navigate(SearchProviderPreference(SearchProviderId.WEB))
        },
    )
    val peopleAdapter = prefs.searchResultPeople.getAdapter()
    val peopleEnabled = rememberPermissionState(android.Manifest.permission.READ_CONTACTS).status.isGranted
    TwoTargetSwitchPreference(
        checked = peopleEnabled && peopleAdapter.state.value,
        onCheckedChange = peopleAdapter::onChange,
        switchEnabled = peopleEnabled,
        label = stringResource(id = R.string.search_pref_result_people_title),
        description = stringResource(id = R.string.search_pref_result_contacts_description),
        onClick = {
            navController.navigate(SearchProviderPreference(SearchProviderId.CONTACTS))
        },
    )
    val filesAdapter = prefs.searchResultFilesToggle.getAdapter()
    val filesEnabled = remember { FileAccessManager.getInstance(context) }.hasAnyPermission.collectAsStateWithLifecycle().value
    TwoTargetSwitchPreference(
        checked = filesEnabled && filesAdapter.state.value,
        onCheckedChange = filesAdapter::onChange,
        switchEnabled = filesEnabled,
        label = stringResource(R.string.search_pref_result_files_title),
        description = stringResource(R.string.search_pref_result_files_description),
        onClick = {
            navController.navigate(SearchProviderPreference(SearchProviderId.FILES))
        },
    )
    TwoTargetSwitchPreference(
        adapter = prefs.searchResultSettingsEntry.getAdapter(),
        label = stringResource(id = R.string.search_pref_result_settings_title),
        onClick = {
            navController.navigate(SearchProviderPreference(SearchProviderId.SETTINGS))
        },
    )
    TwoTargetSwitchPreference(
        adapter = prefs.searchResulRecentSuggestion.getAdapter(),
        label = stringResource(id = R.string.search_pref_result_history_title),
        onClick = {
            navController.navigate(SearchProviderPreference(SearchProviderId.HISTORY))
        },
    )
    SwitchPreference(
        adapter = prefs.searchResultCalculator.getAdapter(),
        label = stringResource(R.string.all_apps_search_result_calculator),
    )
}

@Composable
private fun DrawerAdvancedSearchPreferences() {
    val context = LocalContext.current
    var permissionRefresh by remember { mutableStateOf(0) }
    var pendingCategory by remember { mutableStateOf<PrimeSearchResultPreferences.Category?>(null) }
    var categoryStates by remember { mutableStateOf(PrimeSearchResultPreferences.order(context, PrimeSearchResultPreferences.Surface.DRAWER).associateWith { PrimeSearchResultPreferences.enabled(context, it, PrimeSearchResultPreferences.Surface.DRAWER) }) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionRefresh++
                pendingCategory?.let { category ->
                    if (PrimeSearchPermissions.granted(context, category)) {
                        PrimeSearchResultPreferences.setEnabled(context, category, true, PrimeSearchResultPreferences.Surface.DRAWER)
                        categoryStates = categoryStates + (category to true)
                        pendingCategory = null
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        permissionRefresh++
        pendingCategory?.let { category ->
            if (PrimeSearchPermissions.granted(context, category)) {
                PrimeSearchResultPreferences.setEnabled(context, category, true, PrimeSearchResultPreferences.Surface.DRAWER)
                pendingCategory = null
            }
        }
    }
    fun requestCategory(category: PrimeSearchResultPreferences.Category, surface: PrimeSearchResultPreferences.Surface) {
        pendingCategory = category
        val special = PrimeSearchPermissions.specialAccessIntent(category)
        if (special != null) {
            runCatching { context.startActivity(special) }
        } else {
            val missing = PrimeSearchPermissions.runtimePermissions(category).filter {
                androidx.core.content.ContextCompat.checkSelfPermission(context, it) != android.content.pm.PackageManager.PERMISSION_GRANTED
            }
            if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
        }
    }
    PreferenceGroup(heading = stringResource(R.string.prime_drawer_search_drawer_heading)) {
        Text(stringResource(R.string.prime_drawer_search_drawer_desc))
        var fuzzyEnabled by remember { mutableStateOf(PrimeSearchResultPreferences.fuzzyApps(context, PrimeSearchResultPreferences.Surface.DRAWER)) }
        PreferenceTemplate(
            title = { Text(stringResource(R.string.prime_search_pref_fuzzy)) },
            description = { Text(stringResource(R.string.prime_drawer_search_fuzzy_desc)) },
            endWidget = {
                androidx.compose.material3.Switch(
                    checked = fuzzyEnabled,
                    onCheckedChange = {
                        fuzzyEnabled = it
                        PrimeSearchResultPreferences.setFuzzyApps(context, it, PrimeSearchResultPreferences.Surface.DRAWER)
                    },
                )
            },
            onClick = {
                fuzzyEnabled = !fuzzyEnabled
                PrimeSearchResultPreferences.setFuzzyApps(context, fuzzyEnabled, PrimeSearchResultPreferences.Surface.DRAWER)
            },
        )
        val drawerSurface = PrimeSearchResultPreferences.Surface.DRAWER
        var drawerAutoKeyboard by remember {
            mutableStateOf(PrimeSearchResultPreferences.autoShowKeyboard(context, drawerSurface))
        }
        PreferenceTemplate(
            title = { Text(stringResource(R.string.prime_drawer_search_keyboard)) },
            description = { Text(stringResource(R.string.prime_drawer_search_keyboard_desc)) },
            endWidget = {
                androidx.compose.material3.Switch(
                    checked = drawerAutoKeyboard,
                    onCheckedChange = {
                        drawerAutoKeyboard = it
                        PrimeSearchResultPreferences.setAutoShowKeyboard(context, it, drawerSurface)
                    },
                )
            },
            onClick = {
                drawerAutoKeyboard = !drawerAutoKeyboard
                PrimeSearchResultPreferences.setAutoShowKeyboard(context, drawerAutoKeyboard, drawerSurface)
            },
        )
        var drawerTwoLines by remember {
            mutableStateOf(PrimeSearchResultPreferences.twoLineAppLabels(context, drawerSurface))
        }
        PreferenceTemplate(
            title = { Text(stringResource(R.string.prime_drawer_search_two_lines)) },
            endWidget = {
                androidx.compose.material3.Switch(
                    checked = drawerTwoLines,
                    onCheckedChange = {
                        drawerTwoLines = it
                        PrimeSearchResultPreferences.setTwoLineAppLabels(context, it, drawerSurface)
                    },
                )
            },
            onClick = {
                drawerTwoLines = !drawerTwoLines
                PrimeSearchResultPreferences.setTwoLineAppLabels(context, drawerTwoLines, drawerSurface)
            },
        )
        val drawerCategories = PrimeSearchResultPreferences.order(context, drawerSurface)
        var drawerOrder by remember { mutableStateOf(drawerCategories) }
        var categorySettings by remember { mutableStateOf<PrimeSearchResultPreferences.Category?>(null) }
        Text(stringResource(R.string.prime_search_advanced_results))
        val sharedDrag = remember { CategoryDragState() }
        fun moveDrawerCategory(from: Int, to: Int) {
            if (from !in drawerOrder.indices || to !in drawerOrder.indices || from == to) return
            val updated = drawerOrder.toMutableList()
            updated.add(to, updated.removeAt(from))
            drawerOrder = updated
            PrimeSearchResultPreferences.saveOrder(context, updated, drawerSurface)
        }
        drawerOrder.forEachIndexed { index, category ->
            val needsPermission = PrimeSearchPermissions.required(category) &&
                !PrimeSearchPermissions.granted(context, category)
            val enabled = categoryStates[category] ?: false
            SharedCategoryCard(
                category = category,
                index = index,
                lastIndex = drawerOrder.lastIndex,
                enabled = enabled,
                needsPermission = needsPermission,
                onSettings = { categorySettings = category },
                onMove = ::moveDrawerCategory,
                onEnabled = { value ->
                    PrimeSearchResultPreferences.setEnabled(context, category, value, drawerSurface)
                    categoryStates = categoryStates + (category to PrimeSearchResultPreferences.enabled(context, category, drawerSurface))
                    permissionRefresh++
                },
                onPermission = { requestCategory(category, drawerSurface) },
                dragState = sharedDrag,
            )
        }
        androidx.compose.material3.TextButton(onClick = {
            PrimeSearchResultPreferences.resetOrder(context, drawerSurface)
            drawerOrder = PrimeSearchResultPreferences.order(context, drawerSurface)
        }) { Text(stringResource(R.string.prime_search_advanced_reset_order)) }
        categorySettings?.let { selected ->
            SharedCategorySettingsDialog(
                category = selected,
                surface = drawerSurface,
                permissionRefresh = permissionRefresh,
                onDismiss = { categorySettings = null },
            ) {
                if (selected == PrimeSearchResultPreferences.Category.APPS) {
                    var columns by remember(selected) {
                        mutableStateOf(PrimeSearchResultPreferences.appResultsColumns(context, drawerSurface))
                    }
                    var rows by remember(selected) {
                        mutableStateOf(PrimeSearchResultPreferences.appResultsRows(context, drawerSurface))
                    }
                    var iconSize by remember(selected) {
                        mutableStateOf(PrimeSearchResultPreferences.appResultsIconSizePercent(context, drawerSurface))
                    }
                    var alignment by remember(selected) {
                        mutableStateOf(PrimeSearchResultPreferences.appResultsAlignment(context, drawerSurface))
                    }
                    var showAlignment by remember(selected) { mutableStateOf(false) }
                    Text(stringResource(R.string.prime_search_pref_columns, columns))
                    androidx.compose.material3.Slider(
                        value = columns.toFloat(),
                        onValueChange = {
                            columns = it.roundToInt().coerceIn(3, 5)
                            PrimeSearchResultPreferences.setAppResultsFollowGeneral(context, false, drawerSurface)
                            PrimeSearchResultPreferences.setAppResultsColumns(context, columns, drawerSurface)
                        },
                        valueRange = 3f..5f,
                        steps = 1,
                    )
                    Text(stringResource(R.string.prime_search_advanced_max_rows, rows))
                    androidx.compose.material3.Slider(
                        value = rows.toFloat(),
                        onValueChange = {
                            rows = it.roundToInt().coerceIn(1, 3)
                            PrimeSearchResultPreferences.setAppResultsFollowGeneral(context, false, drawerSurface)
                            PrimeSearchResultPreferences.setAppResultsRows(context, rows, drawerSurface)
                        },
                        valueRange = 1f..3f,
                        steps = 1,
                    )
                    Text(stringResource(R.string.prime_search_pref_icon_size, iconSize))
                    androidx.compose.material3.Slider(
                        value = iconSize.toFloat(),
                        onValueChange = {
                            iconSize = (it.roundToInt() / 5 * 5).coerceIn(60, 150)
                            PrimeSearchResultPreferences.setAppResultsFollowGeneral(context, false, drawerSurface)
                            PrimeSearchResultPreferences.setAppResultsIconSizePercent(context, iconSize, drawerSurface)
                        },
                        valueRange = 60f..150f,
                    )
                    // Live drawer-only preview: independent of Prime Search settings.
                    val previewApps = remember(context) {
                        val pm = context.packageManager
                        pm.getInstalledApplications(0)
                            .asSequence()
                            .filter { pm.getLaunchIntentForPackage(it.packageName) != null }
                            .sortedBy { pm.getApplicationLabel(it).toString().lowercase() }
                            .take(15)
                            .map { pm.getApplicationLabel(it).toString() to it.packageName }
                            .toList()
                    }
                    Text(stringResource(R.string.prime_search_advanced_preview))
                    androidx.compose.material3.Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                        color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        androidx.compose.foundation.layout.Column(modifier = Modifier.padding(8.dp)) {
                            Text(stringResource(R.string.prime_search_pref_apps), modifier = Modifier.padding(6.dp))
                            val geometry = app.lawnchair.prime.search.PrimeAppGridGeometry
                            val density = context.resources.displayMetrics.density
                            val twoLines = PrimeSearchResultPreferences.twoLineAppLabels(context, drawerSurface)
                            val lineCount = if (twoLines) 2 else 1
                            val iconDp = (geometry.iconPx(context, iconSize) / density).dp
                            val rowDp = (geometry.rowHeightPx(context, iconSize, lineCount) / density).dp
                            repeat(rows) { rowIndex ->
                                androidx.compose.foundation.layout.Row(
                                    modifier = Modifier.fillMaxWidth().height(rowDp),
                                ) {
                                    repeat(columns) { columnIndex ->
                                        val app = previewApps.getOrNull(rowIndex * columns + columnIndex)
                                        androidx.compose.foundation.layout.Column(
                                            modifier = Modifier.weight(1f),
                                            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                                        ) {
                                            androidx.compose.foundation.layout.Box(
                                                modifier = Modifier.height(iconDp).fillMaxWidth(),
                                                contentAlignment = androidx.compose.ui.Alignment.Center,
                                            ) {
                                                if (app != null) {
                                                    val icon = remember(app.second) {
                                                        runCatching { context.packageManager.getApplicationIcon(app.second) }
                                                            .getOrNull()
                                                    }
                                                    if (icon != null) {
                                                        androidx.compose.foundation.Image(
                                                            painter = androidx.compose.ui.graphics.painter.BitmapPainter(
                                                                remember(icon) {
                                                                    val bitmap = android.graphics.Bitmap.createBitmap(
                                                                        icon.intrinsicWidth.coerceAtLeast(1),
                                                                        icon.intrinsicHeight.coerceAtLeast(1),
                                                                        android.graphics.Bitmap.Config.ARGB_8888,
                                                                    )
                                                                    val canvas = android.graphics.Canvas(bitmap)
                                                                    icon.setBounds(0, 0, bitmap.width, bitmap.height)
                                                                    icon.draw(canvas)
                                                                    bitmap.asImageBitmap()
                                                                },
                                                            ),
                                                            contentDescription = null,
                                                            modifier = Modifier.size(iconDp),
                                                        )
                                                    }
                                                }
                                            }
                                            Text(
                                                app?.first.orEmpty(),
                                                maxLines = lineCount,
                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Text(stringResource(R.string.prime_search_advanced_alignment))
                    androidx.compose.material3.OutlinedButton(onClick = { showAlignment = true }) {
                        Text(alignment.label)
                    }
                    if (showAlignment) {
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { showAlignment = false },
                            title = { Text(stringResource(R.string.prime_search_advanced_alignment)) },
                            text = {
                                androidx.compose.foundation.layout.Column {
                                    PrimeSearchResultPreferences.AppResultsAlignment.entries.forEach { option ->
                                        Row {
                                            androidx.compose.material3.RadioButton(
                                                selected = alignment == option,
                                                onClick = {
                                                    alignment = option
                                                    PrimeSearchResultPreferences.setAppResultsAlignment(context, option, drawerSurface)
                                                    showAlignment = false
                                                },
                                            )
                                            Text(option.localizedLabel(context))
                                        }
                                    }
                                }
                            },
                            confirmButton = {
                                androidx.compose.material3.TextButton(onClick = { showAlignment = false }) {
                                    Text(stringResource(R.string.prime_search_shared_close))
                                }
                            },
                        )
                    }
                }
                if (PrimeSearchPermissions.required(selected) && !PrimeSearchPermissions.granted(context, selected)) {
                    Text(PrimeSearchPermissions.explanation(context, selected))
                    androidx.compose.material3.TextButton(onClick = { requestCategory(selected, drawerSurface) }) {
                        Text(stringResource(R.string.prime_search_advanced_allow))
                    }
                }
            }
        }

    }

}
