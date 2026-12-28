package app.lawnchair.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.AtomicFile
import com.android.launcher3.LauncherPrefs
import com.android.launcher3.provider.RestoreDbTask
import org.json.JSONObject
import java.util.UUID
import java.io.File

/** Apply staged files only before their owning singleton opens them in a new process. */
internal object PendingBackupRestore {
    private fun pending(context: Context, name: String) =
        File(context.filesDir, "pending-backup-restore/$name")

    private fun copyAtomic(source: File, target: File) {
        target.parentFile?.mkdirs()
        val atomic = AtomicFile(target)
        val output = atomic.startWrite()
        try {
            source.inputStream().use { it.copyTo(output) }
            atomic.finishWrite(output)
        } catch (error: Throwable) {
            atomic.failWrite(output)
            throw error
        }
    }

    private fun workspaceManifest(context: Context) =
        pending(context, "workspace-manifest.json")

    private val workspaceName = Regex("launcher(?:_[A-Za-z0-9]+)*\\.db(?:_[ab])?")
    private val stagedName = Regex("workspace-[A-Za-z0-9-]+\\.db")

    /** Publish the validated workspace only after its full copy is safely staged. */
    @Synchronized
    fun stageWorkspace(
        context: Context, source: File, dbName: String, keepMissingItems: Boolean,
        gridPreferences: Map<String, Any> = emptyMap(),
    ) {
        require(workspaceName.matches(dbName)) { "Invalid workspace database name" }
        val manifest = AtomicFile(workspaceManifest(context))
        val oldStage = runCatching {
            JSONObject(String(manifest.readFully(), Charsets.UTF_8)).getString("file")
        }.getOrNull()
        val name = "workspace-${UUID.randomUUID()}.db"
        val target = pending(context, name)
        copyAtomic(source, target)
        val output = manifest.startWrite()
        try {
            output.write(
                JSONObject().put("file", name).put("database", dbName)
                    .put("keepMissingItems", keepMissingItems)
                    .put("gridPreferences", JSONObject(gridPreferences))
                    .toString().toByteArray(Charsets.UTF_8),
            )
            manifest.finishWrite(output)
        } catch (error: Throwable) {
            manifest.failWrite(output)
            target.delete()
            throw error
        }
        if (oldStage != null && stagedName.matches(oldStage)) pending(context, oldStage).delete()
    }

    /**
     * Called on fresh main-process startup, before Launcher3 or its model opens SQLite.
     * Keep the old database and journal intact if the replacement cannot be written.
     */
    @Synchronized
    fun applyWorkspace(context: Context) {
        val marker = workspaceManifest(context)
        val manifest = AtomicFile(marker)
        val metadata = try {
            JSONObject(String(manifest.readFully(), Charsets.UTF_8))
        } catch (_: java.io.FileNotFoundException) {
            return
        }
        val name = metadata.getString("file")
        val dbName = metadata.getString("database")
        require(stagedName.matches(name) && workspaceName.matches(dbName))
        val source = pending(context, name)
        require(source.isFile) { "Staged workspace is missing" }
        val target = context.getDatabasePath(dbName)
        val moved = mutableListOf<Pair<File, File>>()
        try {
            for (suffix in listOf("-wal", "-shm", "-journal")) {
                val sidecar = File(target.path + suffix)
                val saved = File(sidecar.path + ".prime-before-restore")
                if (sidecar.exists()) {
                    // A previous interrupted restore can leave a saved sidecar; keep it.
                    check(!saved.exists() && sidecar.renameTo(saved)) { "Unable to preserve workspace journal" }
                    moved += sidecar to saved
                }
            }
            copyAtomic(source, target)
        } catch (error: Throwable) {
            moved.asReversed().forEach { (sidecar, saved) -> saved.renameTo(sidecar) }
            throw error
        }
        // Reassert the grid on a fresh process, before IDP and LauncherPrefs are consulted.
        // The old process may have rebuilt its grid between import and restart.
        val prefs = LauncherPrefs.getPrefs(context)
        val editor = prefs.edit()
        metadata.optJSONObject("gridPreferences")?.let { grid ->
            for (key in listOf(
                "pref_workspaceColumns", "pref_workspaceRows",
                "pref_hotseatColumns", "pref_hotseatColumnsUnfolded",
                "pref_hotseatRows", "pref_dockPages",
                "migration_src_hotseat_count", "migration_src_device_type",
            )) {
                if (grid.has(key)) editor.putInt(key, grid.getInt(key))
            }
            if (grid.has("migration_src_workspace_size")) {
                editor.putString("migration_src_workspace_size", grid.getString("migration_src_workspace_size"))
            }
        }
        editor.putString("migration_src_db_file", dbName)
        editor.remove("EMPTY_DATABASE_CREATED")
        editor.remove("EMPTY_DATABASE_CREATED@$dbName")
        check(editor.commit()) { "Unable to apply restored workspace grid" }

        // Only now mark Launcher3 profile/widget remapping as pending.
        RestoreDbTask.setPrimeRestoreKeepMissing(context, metadata.optBoolean("keepMissingItems", true))
        RestoreDbTask.setPending(context)
        manifest.delete()
        check(!marker.exists()) { "Unable to clear pending workspace restore" }
        source.delete()
        for (suffix in listOf("-wal", "-shm", "-journal")) {
            File(target.path + suffix + ".prime-before-restore").delete()
        }
    }

    fun stageRoom(context: Context, source: File) {
        SQLiteDatabase.openDatabase(source.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.rawQuery("PRAGMA quick_check", null).use {
                require(it.moveToFirst() && it.getString(0) == "ok") { "Invalid preferences database" }
            }
            val directory = File(context.filesDir, "wallpapers")
            db.beginTransaction()
            try {
                db.rawQuery("SELECT id, imagePath FROM Wallpapers", null).use { cursor ->
                    while (cursor.moveToNext()) {
                        val filename = File(cursor.getString(1)).name
                        val target = File(directory, filename)
                        if (filename.isNotBlank() && target.canonicalFile.parentFile == directory.canonicalFile && target.isFile) {
                            db.execSQL("UPDATE Wallpapers SET imagePath = ? WHERE id = ?", arrayOf(target.absolutePath, cursor.getLong(0)))
                        } else {
                            db.execSQL("DELETE FROM Wallpapers WHERE id = ?", arrayOf(cursor.getLong(0)))
                        }
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        }
        copyAtomic(source, pending(context, "preferences.db"))
    }

    fun stageDataStore(context: Context, source: File) {
        copyAtomic(source, pending(context, "preferences.preferences_pb"))
    }

    @Synchronized
    fun applyRoom(context: Context) {
        val source = pending(context, "preferences.db")
        if (!source.isFile) return
        val target = context.getDatabasePath("preferences")
        // No Room connection has been opened by this singleton yet.
        copyAtomic(source, target)
        listOf("-wal", "-shm", "-journal").forEach { suffix ->
            val sidecar = File(target.path + suffix)
            check(!sidecar.exists() || sidecar.delete()) { "Unable to remove stale database journal" }
        }
        check(source.delete()) { "Unable to clear pending Room restore" }
    }

    @Synchronized
    fun applyDataStore(context: Context) {
        val source = pending(context, "preferences.preferences_pb")
        if (!source.isFile) return
        copyAtomic(source, File(context.filesDir, "datastore/preferences.preferences_pb"))
        check(source.delete()) { "Unable to clear pending DataStore restore" }
    }
}
