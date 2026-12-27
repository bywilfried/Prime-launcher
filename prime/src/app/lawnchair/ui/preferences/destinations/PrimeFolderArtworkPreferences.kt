package app.lawnchair.ui.preferences.destinations

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.draw.clip
import app.lawnchair.icons.shape.IconShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lawnchair.icons.iconpack.IconPackProvider
import app.lawnchair.icons.picker.IconPickerItem
import app.lawnchair.prime.drawer.PrimeFolderCoverMode
import app.lawnchair.ui.preferences.LocalNavController
import app.lawnchair.ui.preferences.LocalPreferenceInteractor
import app.lawnchair.ui.preferences.components.controls.ClickablePreference
import app.lawnchair.ui.preferences.navigation.IconPicker
import app.lawnchair.ui.util.OnResult
import app.lawnchair.util.appsState
import com.android.launcher3.R
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shared picker for the existing global and advanced closed-folder groups. */
@Composable
internal fun FolderCoverArtPreference(
    art: String,
    appKey: String?,
    candidateKeys: Set<String>?,
    tint: Int,
    style: String,
    scale: Float,
    onArt: (String, String?) -> Unit,
    onReset: (() -> Unit)? = null,
    folderShape: IconShape = effectiveGlobalFolderShape(),
) {
    val context = LocalContext.current
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()
    val currentOnArt by rememberUpdatedState(onArt)
    val packs by LocalPreferenceInteractor.current.iconPacks.collectAsStateWithLifecycle()
    val apps by appsState()
    val selectedApp = apps.firstOrNull { it.key.toString() == appKey }
    val first = candidateKeys?.firstOrNull()?.let { key -> apps.firstOrNull { it.key.toString() == key } }
    val previewApp = if (art == "first") first else selectedApp.takeIf { art == "any" || art == "member" }
    val symbol = PrimeFolderCoverMode.symbols.firstOrNull { art == "symbol:" + it.id }
    val title = when {
        art == "first" -> stringResource(R.string.prime_folder_cover_first)
        art == "any" || art == "member" -> selectedApp?.label ?: stringResource(R.string.prime_folder_cover_missing)
        symbol != null -> stringResource(symbol.label)
        art.startsWith("pack:") -> stringResource(R.string.prime_cover_pack)
        art.startsWith("image:") -> stringResource(R.string.prime_cover_image)
        else -> stringResource(R.string.prime_folder_cover_first)
    }
    val preview = remember(art, tint) { PrimeFolderCoverMode.artwork(context, art, tint) }
    var dialog by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }

    fun fail() = Toast.makeText(context, R.string.prime_cover_import_failed, Toast.LENGTH_SHORT).show()
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val result = withContext(Dispatchers.IO) { PrimeFolderCoverMode.importImage(context, uri) }
            if (result != null) currentOnArt(result, null) else fail()
        }
    }
    // The existing icon-pack picker returns an IconPickerItem, but does not modify any app
    // overrides unless its own app-specific caller does so. Snapshot just the chosen artwork.
    OnResult<IconPickerItem> { item ->
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val pack = IconPackProvider.INSTANCE.get(context).getIconPack(item.packPackageName) ?: return@runCatching null
                    pack.load()
                    pack.getIcon(item.toIconEntry(), context.resources.displayMetrics.densityDpi)
                        ?.let(PrimeFolderCoverMode::snapshotDrawable)
                }.getOrNull()
            }
            if (result != null) currentOnArt(result, null) else fail()
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val coverMask = remember(folderShape) {
            GenericShape { size, _ ->
                val path = folderShape.getMaskPath()
                path.transform(android.graphics.Matrix().apply { setScale(size.width / 100f, size.height / 100f) })
                addPath(path.asComposePath())
            }
        }
        Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.fillMaxSize().clip(coverMask).background(
                    if (style == "frame") MaterialTheme.colorScheme.surfaceVariant else Color.Transparent,
                ),
                contentAlignment = Alignment.Center,
            ) {
                val side = 72.dp * scale * if (style == "frame") 0.72f else 1f
                if (previewApp != null) {
                    Image(previewApp.icon.asImageBitmap(), title, Modifier.size(side))
                } else if (preview != null) {
                    Image(rememberDrawablePainter(preview), title, Modifier.size(side))
                } else {
                    val placeholder = remember(tint) { PrimeFolderCoverMode.artwork(context, "symbol:folder", tint) }
                    Image(rememberDrawablePainter(placeholder), title, Modifier.size(side))
                }
            }
            if (style == "badge") {
                val badge = remember { PrimeFolderCoverMode.artwork(context, "symbol:folder", 0xFF353535.toInt()) }
                Box(Modifier.align(Alignment.BottomStart).size(23.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
                    Image(rememberDrawablePainter(badge), null, Modifier.size(15.dp))
                }
            }
        }
        Text(title, Modifier.padding(start = 16.dp).weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
    ClickablePreference(
        label = stringResource(R.string.prime_cover_source),
        subtitle = title,
        onClick = { dialog = "source" },
    )
    if (dialog == "source") AlertDialog(
        onDismissRequest = { dialog = "" },
        title = { Text(stringResource(R.string.prime_cover_source)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (onReset != null) TextButton(onClick = { dialog = ""; onReset() }) {
                    Text(stringResource(R.string.prime_advanced_inherited))
                }
                TextButton(onClick = { dialog = ""; onArt("first", null) }) {
                    Text(stringResource(R.string.prime_folder_cover_first))
                }
                if (candidateKeys != null) {
                    TextButton(onClick = { search = ""; dialog = "member" }) { Text(stringResource(R.string.prime_cover_member)) }
                    TextButton(onClick = { search = ""; dialog = "any" }) { Text(stringResource(R.string.prime_cover_any_app)) }
                }
                TextButton(onClick = { dialog = "symbols" }) { Text(stringResource(R.string.prime_cover_symbols)) }
                TextButton(onClick = { dialog = "packs" }) { Text(stringResource(R.string.prime_cover_pack)) }
                TextButton(onClick = { dialog = ""; imagePicker.launch(arrayOf("image/*")) }) { Text(stringResource(R.string.prime_cover_image)) }
            }
        },
        confirmButton = { TextButton(onClick = { dialog = "" }) { Text(stringResource(android.R.string.cancel)) } },
    )
    if (dialog == "member" || dialog == "any") {
        val mode = dialog
        val filtered = apps.filter {
            (mode == "any" || it.key.toString() in candidateKeys.orEmpty()) && it.label.contains(search, ignoreCase = true)
        }
        AlertDialog(
            onDismissRequest = { dialog = "" },
            title = { Text(stringResource(if (mode == "member") R.string.prime_cover_member else R.string.prime_cover_any_app)) },
            text = {
                Column {
                    OutlinedTextField(search, { search = it }, singleLine = true,
                        label = { Text(stringResource(R.string.prime_cover_search_apps)) })
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(filtered, key = { it.key.toString() }) { app ->
                            Row(Modifier.fillMaxWidth().clickable { onArt(mode, app.key.toString()); dialog = "" }.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Image(app.icon.asImageBitmap(), null, Modifier.size(32.dp))
                                Text(app.label, Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = "" }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
    if (dialog == "symbols") AlertDialog(
        onDismissRequest = { dialog = "" },
        title = { Text(stringResource(R.string.prime_cover_symbols)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PrimeFolderCoverMode.symbols.chunked(3).forEach { group ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        group.forEach { symbol ->
                            val d = remember(symbol, tint) { PrimeFolderCoverMode.artwork(context, "symbol:" + symbol.id, tint) }
                            Column(
                                Modifier.weight(1f).clickable { onArt("symbol:" + symbol.id, null); dialog = "" }.padding(6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Image(rememberDrawablePainter(d), null, Modifier.size(40.dp))
                                Text(stringResource(symbol.label), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { dialog = "" }) { Text(stringResource(android.R.string.cancel)) } },
    )
    if (dialog == "packs") AlertDialog(
        onDismissRequest = { dialog = "" },
        title = { Text(stringResource(R.string.prime_cover_pack)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val custom = packs.filter { it.packageName.isNotEmpty() }
                if (custom.isEmpty()) Text(stringResource(R.string.prime_cover_no_packs))
                custom.forEach { pack ->
                    TextButton(onClick = { dialog = ""; navController.navigate(IconPicker(pack.packageName)) }) { Text(pack.name) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { dialog = "" }) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
internal fun FolderCoverStylePreference(style: String, onChange: (String) -> Unit, onReset: (() -> Unit)? = null) {
    val options = listOf("plain" to R.string.prime_cover_plain, "badge" to R.string.prime_cover_badge, "frame" to R.string.prime_cover_frame)
    var show by remember { mutableStateOf(false) }
    ClickablePreference(
        label = stringResource(R.string.prime_cover_style),
        subtitle = stringResource(options.firstOrNull { it.first == style }?.second ?: R.string.prime_cover_plain),
        onClick = { show = true },
    )
    if (show) AlertDialog(
        onDismissRequest = { show = false },
        title = { Text(stringResource(R.string.prime_cover_style)) },
        text = {
            Column {
                if (onReset != null) TextButton(onClick = { show = false; onReset() }) { Text(stringResource(R.string.prime_advanced_inherited)) }
                options.forEach { (key, label) ->
                    TextButton(onClick = { show = false; onChange(key) }) { Text(stringResource(label)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { show = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
internal fun FolderCoverTintPreference(tint: Int, onChange: (Int) -> Unit, onReset: (() -> Unit)? = null) {
    var show by remember { mutableStateOf(false) }
    val colors = listOf(0xFFE6B35A, 0xFFEF7575, 0xFFED934B, 0xFFA3CF70, 0xFF63C9B6,
        0xFF77B6FF, 0xFFABA0F5, 0xFFF29BCD, 0xFFF5F5F5, 0xFF424242).map { it.toInt() }
    ClickablePreference(
        label = stringResource(R.string.prime_cover_tint),
        subtitle = "#%06X".format(tint and 0xFFFFFF),
        onClick = { show = true },
    )
    if (show) AlertDialog(
        onDismissRequest = { show = false },
        title = { Text(stringResource(R.string.prime_cover_tint)) },
        text = {
            Column {
                if (onReset != null) TextButton(onClick = { show = false; onReset() }) { Text(stringResource(R.string.prime_advanced_inherited)) }
                colors.chunked(5).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        row.forEach { color ->
                            TextButton(onClick = { show = false; onChange(color) }, contentPadding = PaddingValues(4.dp)) {
                                Box(Modifier.size(30.dp).background(Color(color), CircleShape))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { show = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
}
