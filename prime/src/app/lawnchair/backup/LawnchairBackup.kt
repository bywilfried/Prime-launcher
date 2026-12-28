package app.lawnchair.backup

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.database.sqlite.SQLiteDatabase
import android.database.DatabaseUtils
import android.util.Xml
import com.android.launcher3.LauncherPrefs
import org.xmlpull.v1.XmlPullParser
import androidx.core.graphics.drawable.toBitmap
import app.lawnchair.LawnchairProto.BackupInfo
import app.lawnchair.util.hasFlag
import app.lawnchair.util.scaleDownTo
import app.lawnchair.util.scaleDownToDisplaySize
import app.lawnchair.wallpaper.WallpaperColorsCompat
import app.lawnchair.wallpaper.WallpaperManagerCompat
import com.android.launcher3.BuildConfig
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherFiles
import com.android.launcher3.R
import com.android.launcher3.model.PrimePinnedDrawerShortcuts
import com.android.launcher3.model.DeviceGridState
import com.android.launcher3.util.Executors
import java.util.concurrent.Callable
import com.google.protobuf.Timestamp
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LawnchairBackup(
    private val context: Context,
    private val uri: Uri,
) {
    lateinit var info: BackupInfo
    var screenshot: Bitmap? = null
    var wallpaper: Bitmap? = null

    suspend fun readInfoAndPreview() {
        var tmpScreenshot: Bitmap? = null
        var tmpWallpaper: Bitmap? = null
        readZip(
            mapOf(
                INFO_FILE_NAME to { info = BackupInfo.newBuilder().mergeFrom(it).build() },
                SCREENSHOT_FILE_NAME to { tmpScreenshot = BitmapFactory.decodeStream(it) },
                WALLPAPER_FILE_NAME to { tmpWallpaper = BitmapFactory.decodeStream(it) },
            ),
        )
        val size = max(info.previewWidth, info.previewHeight).coerceAtMost(4000)
        screenshot = tmpScreenshot?.scaleDownTo(size)
        wallpaper = tmpWallpaper?.scaleDownToDisplaySize(context)
    }

    suspend fun restore(selectedContents: Int, keepMissingItems: Boolean = true) {
        val handlers = mutableMapOf<String, suspend (InputStream) -> Unit>()
        val contents = selectedContents and info.contents
        if (contents.hasFlag(INCLUDE_LAYOUT_AND_SETTINGS)) {
            EXTRA_PREF_STORES.forEach { store ->
                handlers["$store.xml"] = { input ->
                    restoreLauncherPreferences(input, context.getSharedPreferences(store, Context.MODE_PRIVATE))
                }
            }
            handlers[WEB_SHORTCUTS_FILE_NAME] = { input ->
                PrimePinnedDrawerShortcuts.importBackup(context, input.bufferedReader().readText())
            }
        }
        if (contents.hasFlag(INCLUDE_THEME_CUSTOMIZATIONS)) {
            handlers[THEME_FILE_NAME] = { PrimeThemeBackup.restore(context, it) }
        }
        if (contents.hasFlag(INCLUDE_WALLPAPER)) {
            handlers[WALLPAPER_FILE_NAME] = {
                val wallpaperManager = WallpaperManager.getInstance(context)
                wallpaperManager.setBitmap(BitmapFactory.decodeStream(it))
            }
        }
        // Stage the workspace until all preferences have been restored. The archive's
        // entry order must not decide which grid-specific database receives the layout.
        val stagedWorkspace = File.createTempFile("prime-workspace-restore-", ".db", context.cacheDir)
        val stagedRoom = File.createTempFile("prime-room-", ".db", context.cacheDir)
        val stagedDataStore = File.createTempFile("prime-datastore-", ".preferences_pb", context.cacheDir)
        var hasWorkspace = false
        var hasRoom = false
        var hasDataStore = false
        var archivedLauncherPreferences: MutableMap<String, Any>? = null
        var restoredGrid: RestoredWorkspaceGrid? = null
        try {
            if (contents.hasFlag(INCLUDE_LAYOUT_AND_SETTINGS)) {
                // Validate database entries before writing any live preferences, web shortcuts,
                // themes or assets. Archive order must not affect database validation.
                val stagedHandlers = mutableMapOf<String, suspend (InputStream) -> Unit>()
                stagedHandlers[PREFS_FILE_NAME] = { input ->
                    archivedLauncherPreferences = readLauncherPreferences(input)
                }
                stagedHandlers[PREFS_DB_FILE_NAME] = { input ->
                    stagedRoom.outputStream().use { input.copyTo(it) }
                    SQLiteDatabase.openDatabase(stagedRoom.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                        db.rawQuery("PRAGMA quick_check", null).use {
                            require(it.moveToFirst() && it.getString(0) == "ok") { "Invalid preferences database" }
                        }
                    }
                    hasRoom = true
                }
                stagedHandlers[PREFS_DATASTORE_FILE_NAME] = { input ->
                    stagedDataStore.outputStream().use { input.copyTo(it) }
                    hasDataStore = true
                }
                stagedHandlers[LAUNCHER_DB_FILE_NAME] = { input ->
                    stagedWorkspace.outputStream().use { output -> input.copyTo(output) }
                    SQLiteDatabase.openDatabase(
                        stagedWorkspace.absolutePath,
                        null,
                        SQLiteDatabase.OPEN_READONLY,
                    ).use { db ->
                        db.rawQuery("PRAGMA quick_check", null).use {
                            require(it.moveToFirst() && it.getString(0) == "ok") { "Invalid workspace database" }
                        }
                        val count = DatabaseUtils.longForQuery(
                            db,
                            "SELECT COUNT(*) FROM favorites",
                            null,
                        )
                        require(count > 0L) { "Backup workspace database contains no items" }
                    }
                    hasWorkspace = true
                }
                readZip(stagedHandlers)
                check(hasWorkspace) { "Backup workspace database is missing" }
                val grid = info.gridState
                restoredGrid = RestoredWorkspaceGrid.resolve(
                    grid.gridSize, grid.hotseatCount, grid.deviceType,
                    grid.deviceType == com.android.launcher3.InvariantDeviceProfile.TYPE_MULTI_DISPLAY,
                    archivedLauncherPreferences ?: LauncherPrefs.getPrefs(context).all,
                )
            }
            if (contents.hasFlag(INCLUDE_LAYOUT_AND_SETTINGS)) {
                // Older archives do not contain individual widget customizations.
                // Never reuse unrelated overrides from the destination device.
                PrimeWidgetRestoreSettings.clearForImport(context)
            }
            readZip(handlers, restoreAssets = contents.hasFlag(INCLUDE_LAYOUT_AND_SETTINGS))
            if (contents.hasFlag(INCLUDE_LAYOUT_AND_SETTINGS)) {
                val grid = requireNotNull(restoredGrid)
                // Apply the archive's preferences together with the authoritative grid values.
                // If an older archive has no preferences file, change only grid-related keys.
                val restored = archivedLauncherPreferences
                val values = (restored ?: mutableMapOf()).apply {
                    putAll(grid.preferences)
                    remove("EMPTY_DATABASE_CREATED")
                    keys.removeAll { it.startsWith("EMPTY_DATABASE_CREATED@") }
                }
                writeLauncherPreferences(
                    LauncherPrefs.getPrefs(context), values, clear = restored != null,
                )
                // Keep all SQLite and DataStore connections in this process intact.
                // Apply the workspace on fresh startup, before Launcher3 opens its model.
                if (hasRoom) PendingBackupRestore.stageRoom(context, stagedRoom)
                if (hasDataStore) PendingBackupRestore.stageDataStore(context, stagedDataStore)
                PrimeWidgetRestoreSettings.snapshot(context, stagedWorkspace)
                PendingBackupRestore.stageWorkspace(context, stagedWorkspace, grid.database, keepMissingItems, grid.preferences)
            }
        } finally {
            stagedWorkspace.delete()
            stagedRoom.delete()
            stagedDataStore.delete()
        }
    }

    /**
     * Restore through the live SharedPreferences instance rather than replacing its XML on disk.
     * LauncherPrefs and Prime drawer repositories cache this instance; a raw file replacement
     * leaves the old values in memory and they can be written back during launcher restart.
     */
    private fun restoreLauncherPreferences(
        input: InputStream,
        preferences: android.content.SharedPreferences = LauncherPrefs.getPrefs(context),
    ) {
        writeLauncherPreferences(preferences, readLauncherPreferences(input), clear = true)
    }

    private fun readLauncherPreferences(input: InputStream): MutableMap<String, Any> {
        val parser = Xml.newPullParser()
        parser.setInput(input, "UTF-8")
        val values = linkedMapOf<String, Any>()
        parser.nextTag()
        parser.require(XmlPullParser.START_TAG, null, "map")
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                val name = parser.getAttributeValue(null, "name")
                val value = parser.getAttributeValue(null, "value")
                if (name != null) {
                    when (parser.name) {
                        "string" -> values[name] = parser.nextText()
                        "boolean" -> if (value != null) values[name] = value.toBoolean()
                        "int" -> if (value != null) values[name] = value.toInt()
                        "long" -> if (value != null) values[name] = value.toLong()
                        "float" -> if (value != null) values[name] = value.toFloat()
                        "set" -> {
                            val strings = linkedSetOf<String>()
                            while (parser.next() != XmlPullParser.END_TAG || parser.name != "set") {
                                check(parser.eventType != XmlPullParser.END_DOCUMENT) { "Invalid preferences set" }
                                if (parser.eventType == XmlPullParser.START_TAG && parser.name == "string") {
                                    strings.add(parser.nextText())
                                }
                            }
                            values[name] = strings
                        }
                    }
                }
            }
            event = parser.next()
        }
        return values
    }

    private fun writeLauncherPreferences(
        preferences: android.content.SharedPreferences,
        values: Map<String, Any>,
        clear: Boolean,
    ) {
        val editor = preferences.edit()
        if (clear) editor.clear()
        if (preferences === LauncherPrefs.getPrefs(context)) {
            // A restored nonempty DB must never inherit an empty-database marker.
            editor.remove("EMPTY_DATABASE_CREATED")
            values["migration_src_db_file"]?.let { editor.remove("EMPTY_DATABASE_CREATED@$it") }
        }
        values.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        check(editor.commit()) { "Failed to restore launcher preferences" }
    }

    private suspend fun readZip(
        handlers: Map<String, suspend (InputStream) -> Unit>,
        restoreAssets: Boolean = false,
    ) {
        withContext(Dispatchers.IO) {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r")!!
            pfd.use {
                FileInputStream(it.fileDescriptor).use { inStream ->
                    ZipInputStream(inStream).use { zipIs ->
                        var entry: ZipEntry?
                        while (true) {
                            entry = zipIs.nextEntry
                            if (entry == null) break
                            val handler = handlers[entry.name]
                            if (handler != null) handler(zipIs)
                            else if (restoreAssets && !entry.isDirectory) restoreAsset(entry.name, zipIs)
                        }
                    }
                }
            }
        }
    }

    private fun restoreAsset(name: String, input: InputStream) {
        val parts = name.split('/')
        if (parts.size != 3 || parts[0] != "assets" || parts[1] !in ASSET_DIRS) return
        val filename = parts[2]
        require(filename.isNotBlank() && filename != "." && filename != ".." && !filename.contains('\\'))
        val directory = File(context.filesDir, parts[1]).apply { mkdirs() }
        val target = File(directory, filename)
        require(target.canonicalFile.parentFile == directory.canonicalFile)
        val temporary = File.createTempFile("restore-", ".tmp", directory)
        try {
            temporary.outputStream().use { output ->
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 64L * 1024 * 1024) { "Backup asset exceeds size limit" }
                    output.write(buffer, 0, count)
                }
            }
            check(temporary.renameTo(target)) { "Unable to restore asset" }
        } finally {
            temporary.delete()
        }
    }

    companion object {
        private const val BACKUP_VERSION = 1
        private const val PREFS_FILE_NAME = "${LauncherFiles.SHARED_PREFERENCES_KEY}.xml"
        private val EXTRA_PREF_STORES = listOf(
            "prime_search_result_preferences",
            "prime_drawer_search_result_preferences",
            "prime_search_sources",
            "prime_drawer_search_sources",
            "prime_web_apps",
            "prime_widget_margins",
            "prime_widget_corners",
            PrimeWidgetRestoreSettings.PENDING_PREFS,
        )
        private const val PREFS_DB_FILE_NAME = "preferences"
        private const val PREFS_DATASTORE_FILE_NAME = "preferences.preferences_pb"

        const val INFO_FILE_NAME = "info.pb"
        const val WALLPAPER_FILE_NAME = "wallpaper.png"
        const val SCREENSHOT_FILE_NAME = "screenshot.png"
        const val LAUNCHER_DB_FILE_NAME = "launcher.db"
        const val RESTORED_DB_FILE_NAME = "restored.db"

        const val INCLUDE_LAYOUT_AND_SETTINGS = 1 shl 0
        const val INCLUDE_WALLPAPER = 1 shl 1
        const val INCLUDE_THEME_CUSTOMIZATIONS = 1 shl 2
        private const val THEME_FILE_NAME = "prime_theme_preferences.json"
        private const val WEB_SHORTCUTS_FILE_NAME = "prime_drawer_web_shortcuts.json"

        const val MIME_TYPE = "application/zip"
        val EXTRA_MIME_TYPES = arrayOf(MIME_TYPE, "application/x-zip", "application/octet-stream")

        val contentOptions = listOf(
            INCLUDE_LAYOUT_AND_SETTINGS to R.string.backup_content_layout_and_settings,
            INCLUDE_WALLPAPER to R.string.backup_content_wallpaper,

        )

        fun generateBackupFileName(): String {
            val fileName = "Prime_Launcher_Backup ${SimpleDateFormat.getDateTimeInstance().format(Date())}"
            return "$fileName.primebackup"
        }

        fun getFiles(context: Context, forRestore: Boolean): Map<String, File> {
            return mapOf(
                LAUNCHER_DB_FILE_NAME to launcherDbFile(context, forRestore),
                PREFS_FILE_NAME to prefsFile(context),
                PREFS_DB_FILE_NAME to prefsDbFile(context),
                PREFS_DATASTORE_FILE_NAME to prefsDataStoreFile(context),
            )
        }

        private fun snapshotWorkspace(context: Context, expectedDbName: String): File =
            Executors.MODEL_EXECUTOR.submit(Callable {
                val database = LauncherAppState.getInstance(context).model.modelDbController.db
                val source = File(database.path)
                check(source.name == expectedDbName && source.isFile) { "Workspace grid changed during backup" }
                database.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use {
                    check(it.moveToFirst() && it.getInt(0) == 0) { "Workspace database is busy" }
                }
                val snapshot = File.createTempFile("prime-workspace-backup-", ".db", context.cacheDir)
                try {
                    source.inputStream().use { input -> snapshot.outputStream().use { input.copyTo(it) } }
                    snapshot
                } catch (error: Throwable) {
                    snapshot.delete()
                    throw error
                }
            }).get()

        @SuppressLint("MissingPermission")
        suspend fun create(context: Context, contents: Int, screenshotBitmap: Bitmap, fileUri: Uri) {
            val idp = LauncherAppState.getIDP(context)
            if (contents.hasFlag(INCLUDE_LAYOUT_AND_SETTINGS)) {
                val database = app.lawnchair.data.AppDatabase.INSTANCE.get(context)
                withContext(Dispatchers.IO) { database.checkpoint() }
            }
            val createdAt = Timestamp.newBuilder()
                .setSeconds(System.currentTimeMillis() / 1000)
            val colorHints = WallpaperManagerCompat.INSTANCE.get(context).wallpaperColors?.colorHints ?: 0
            val wallpaperSupportsDarkText = (colorHints and WallpaperColorsCompat.HINT_SUPPORTS_DARK_TEXT) != 0
            val info = BackupInfo.newBuilder()
                .setLawnchairVersion(BuildConfig.VERSION_CODE)
                .setBackupVersion(BACKUP_VERSION)
                .setCreatedAt(createdAt)
                .setContents(contents)
                .setGridState(DeviceGridState(idp).toProtoMessage())
                .setPreviewWidth(screenshotBitmap.width)
                .setPreviewHeight(screenshotBitmap.height)
                .setPreviewDarkText(wallpaperSupportsDarkText)
                .build()

            val pfd = context.contentResolver.openFileDescriptor(fileUri, "w")!!
            withContext(Dispatchers.IO) {
                pfd.use {
                    val workspaceSnapshot = if (contents.hasFlag(INCLUDE_LAYOUT_AND_SETTINGS)) {
                        snapshotWorkspace(context, idp.dbFile)
                    } else null
                    try {
                        ZipOutputStream(FileOutputStream(pfd.fileDescriptor).buffered()).use { out ->
                            out.putNextEntry(ZipEntry(INFO_FILE_NAME))
                            info.writeTo(out)

                            if (contents.hasFlag(INCLUDE_WALLPAPER)) {
                                val wallpaperManager = WallpaperManager.getInstance(context)
                                val wallpaperBitmap = wallpaperManager.drawable?.toBitmap()
                                if (wallpaperBitmap != null) {
                                    out.putNextEntry(ZipEntry(WALLPAPER_FILE_NAME))
                                    wallpaperBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                                }
                            }
                            if (contents.hasFlag(INCLUDE_LAYOUT_AND_SETTINGS)) {
                                out.putNextEntry(ZipEntry(SCREENSHOT_FILE_NAME))
                                screenshotBitmap.compress(Bitmap.CompressFormat.PNG, 85, out)
                            }

                            if (contents.hasFlag(INCLUDE_THEME_CUSTOMIZATIONS)) {
                                out.putNextEntry(ZipEntry(THEME_FILE_NAME))
                                PrimeThemeBackup.write(context, out)
                                out.closeEntry()
                            }
                            if (contents.hasFlag(INCLUDE_LAYOUT_AND_SETTINGS)) {
                                out.putNextEntry(ZipEntry(WEB_SHORTCUTS_FILE_NAME))
                                out.write(PrimePinnedDrawerShortcuts.exportBackup(context).toByteArray(Charsets.UTF_8))
                                out.closeEntry()
                            }
                            if (contents.hasFlag(INCLUDE_LAYOUT_AND_SETTINGS)) {
                                EXTRA_PREF_STORES.forEach { store ->
                                    out.putNextEntry(ZipEntry("$store.xml"))
                                    writeExtraPreferences(context.getSharedPreferences(store, Context.MODE_PRIVATE), out)
                                    out.closeEntry()
                                }
                            }
                            if (contents.hasFlag(INCLUDE_LAYOUT_AND_SETTINGS)) {
                                writeAssets(context, out)
                                out.putNextEntry(ZipEntry(PREFS_FILE_NAME))
                                writeExtraPreferences(LauncherPrefs.getPrefs(context), out)
                                out.closeEntry()
                                getFiles(context, forRestore = false).filterKeys { it != PREFS_FILE_NAME }.entries.forEach {
                                    val file = if (it.key == LAUNCHER_DB_FILE_NAME) {
                                        requireNotNull(workspaceSnapshot)
                                    } else it.value
                                    if (!file.exists()) return@forEach
                                    out.putNextEntry(ZipEntry(it.key))
                                    file.inputStream().use { input -> input.copyTo(out) }
                                }
                            }
                        }
                    } finally {
                        workspaceSnapshot?.delete()
                    }
                }
            }
        }

        // Only user-imported fonts and wallpaper history images, never caches.
        private val ASSET_DIRS = listOf("customFonts", "wallpapers")

        private fun writeAssets(context: Context, out: ZipOutputStream) {
            ASSET_DIRS.forEach { directory ->
                File(context.filesDir, directory).listFiles().orEmpty()
                    .filter { it.isFile && it.canonicalFile.parentFile == File(context.filesDir, directory).canonicalFile }
                    .sortedBy { it.name }.forEach { file ->
                        out.putNextEntry(ZipEntry("assets/$directory/${file.name}"))
                        file.inputStream().use { it.copyTo(out) }
                        out.closeEntry()
                    }
            }
        }

        private fun writeExtraPreferences(
            preferences: android.content.SharedPreferences,
            output: java.io.OutputStream,
        ) {
            val xml = Xml.newSerializer()
            xml.setOutput(output, "UTF-8")
            xml.startDocument("UTF-8", true)
            xml.startTag(null, "map")
            preferences.all.toSortedMap().forEach { (key, value) ->
                val type = when (value) {
                    is String -> "string"
                    is Boolean -> "boolean"
                    is Int -> "int"
                    is Long -> "long"
                    is Float -> "float"
                    is Set<*> -> "set"
                    else -> error("Unsupported search preference type: $key")
                }
                xml.startTag(null, type)
                xml.attribute(null, "name", key)
                when (value) {
                    is String -> xml.text(value)
                    is Set<*> -> value.filterIsInstance<String>().sorted().forEach {
                        xml.startTag(null, "string")
                        xml.text(it)
                        xml.endTag(null, "string")
                    }
                    else -> xml.attribute(null, "value", value.toString())
                }
                xml.endTag(null, type)
            }
            xml.endTag(null, "map")
            xml.endDocument()
            xml.flush()
        }

        private fun launcherDbFile(context: Context, forRestore: Boolean): File {
            val dbName = if (forRestore) RESTORED_DB_FILE_NAME else LauncherAppState.getIDP(context).dbFile
            return context.getDatabasePath(dbName)
        }

        private fun prefsFile(context: Context): File {
            val dir = context.cacheDir.parent
            return File(dir, "shared_prefs/$PREFS_FILE_NAME")
        }

        private fun prefsDbFile(context: Context): File {
            return context.getDatabasePath(PREFS_DB_FILE_NAME)
        }

        private fun prefsDataStoreFile(context: Context): File {
            return File(context.filesDir, "datastore/${PREFS_DATASTORE_FILE_NAME}")
        }
    }
}
