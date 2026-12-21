package app.lawnchair.prime.drawer

import android.content.ComponentName
import android.content.Context
import android.os.UserHandle
import android.util.Log
import app.lawnchair.data.AppDatabase
import app.lawnchair.data.iconoverride.IconOverrideRepository
import app.lawnchair.predictions.LawnchairPredictionManager
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import com.android.launcher3.util.ComponentKey
import kotlinx.coroutines.runBlocking

/**
 * Migrate only aliases verified by PrimeLauncherAliasResolver. The model worker runs
 * this before reading icons or rebinding apps, including during a cold load.
 */
object PrimeAppAliasMigration {
    private const val TAG = "PrimeAppAliasMigration"

    private inline fun safely(label: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            // A failure in one store must not prevent migration of the other stores.
            Log.w(TAG, "Could not migrate $label", e)
        }
    }

    @JvmStatic
    fun migrate(context: Context, aliases: Map<ComponentName, ComponentName>, user: UserHandle) {
        if (aliases.isEmpty()) return
        val ordered = aliases.entries.sortedBy { it.key.flattenToString() }
            .associate { it.key to it.value }
        val components = ordered.entries.associate {
            ComponentKey(it.key, user) to ComponentKey(it.value, user)
        }
        val strings = components.entries.associate { it.key.toString() to it.value.toString() }

        safely("categories") {
            PrimeDrawerTabsRepository(context).migrateAppAliases(ordered, user)
        }
        safely("custom app names") {
            PreferenceManager.getInstance(context).customAppName.remapKeys(components)
        }
        safely("hidden apps and gestures") {
            PreferenceManager2.INSTANCE.get(context).migrateAppAliasPreferences(ordered, user)
        }
        safely("classic drawer folders") {
            val database = AppDatabase.INSTANCE.get(context)
            runBlocking { database.folderDao().migrateAliasItems(strings) }
        }
        safely("custom icons") {
            val repository = IconOverrideRepository.INSTANCE.get(context)
            runBlocking { repository.migrateAliasOverrides(components) }
        }
        safely("app launch history and dismissed predictions") {
            LawnchairPredictionManager.getInstance(context).migrateAliases(ordered, user)
        }
    }

    /** Gather only persisted references; the resolver inspects packages with a missing entry. */
    @JvmStatic
    fun getStoredKeys(context: Context): Set<ComponentKey> {
        val result = mutableSetOf<ComponentKey>()
        safely("category keys") {
            result.addAll(PrimeDrawerTabsRepository(context).getStoredAppKeys())
        }
        safely("custom name keys") {
            result.addAll(PreferenceManager.getInstance(context).customAppName.get().keys)
        }
        safely("hidden app and gesture keys") {
            result.addAll(PreferenceManager2.INSTANCE.get(context).getStoredAliasKeys())
        }
        safely("folder and icon keys") {
            val database = AppDatabase.INSTANCE.get(context)
            runBlocking {
                result.addAll(database.folderDao().getAllFolderItems().mapNotNull { item ->
                    item.componentKey?.let(ComponentKey::fromString)
                })
                result.addAll(database.iconOverrideDao().getAll().map { it.target })
            }
        }
        safely("prediction keys") {
            result.addAll(LawnchairPredictionManager.getInstance(context).getStoredAliasKeys())
        }
        return result
    }
}
