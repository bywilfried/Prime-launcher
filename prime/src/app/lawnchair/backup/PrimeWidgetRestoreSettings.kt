package app.lawnchair.backup

import android.content.ComponentName
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.model.data.LauncherAppWidgetInfo
import com.android.launcher3.widget.PrimeWidgetMargins
import java.io.File
import org.json.JSONObject

/**
 * Widget host IDs are local to an Android installation. Keep backed-up overrides
 * separate from live host-ID preferences until the corresponding row gets a new ID.
 */
object PrimeWidgetRestoreSettings {
    const val PENDING_PREFS = "prime_widget_restore_overrides"
    private const val MARGINS = "prime_widget_margins"
    private const val CORNERS = "prime_widget_corners"

    private fun prefs(context: Context, name: String) =
        context.getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun key(rowId: Int, widgetId: Int, provider: String) =
        "$rowId:$widgetId:$provider"

    fun clearForImport(context: Context) {
        listOf(MARGINS, CORNERS, PENDING_PREFS).forEach {
            check(prefs(context, it).edit().clear().commit())
        }
    }

    /** Snapshot every backed-up widget before any new host ID can overwrite its preferences. */
    fun snapshot(context: Context, workspace: File) {
        val pending = prefs(context, PENDING_PREFS)
        val oldPending = pending.all
        val corners = prefs(context, CORNERS)
        val editor = pending.edit().clear()
        SQLiteDatabase.openDatabase(workspace.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery(
                "SELECT _id, appWidgetId, appWidgetProvider, restored FROM favorites WHERE itemType = ?",
                arrayOf(Favorites.ITEM_TYPE_APPWIDGET.toString()),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val rowId = cursor.getInt(0)
                    val widgetId = cursor.getInt(1)
                    val provider = ComponentName.unflattenFromString(cursor.getString(2) ?: continue)
                        ?.flattenToString() ?: continue
                    val status = cursor.getInt(3)
                    val key = key(rowId, widgetId, provider)
                    val waiting = status and LauncherAppWidgetInfo.FLAG_ID_NOT_VALID != 0 &&
                        status and LauncherAppWidgetInfo.FLAG_ID_ALLOCATED == 0
                    val saved = if (waiting) oldPending[key] as? String else null
                    val values = saved ?: JSONObject().apply {
                        val margins = PrimeWidgetMargins.readOverrides(context, widgetId)
                        for (side in margins.indices) {
                            if (margins[side] != PrimeWidgetMargins.INHERIT) {
                                put("margin$side", margins[side])
                            }
                        }
                        if (widgetId > 0 && corners.contains(widgetId.toString())) {
                            put("corner", corners.getInt(widgetId.toString(), 0).coerceIn(0, 32))
                        }
                    }.toString()
                    editor.putString(key, values)
                }
            }
        }
        check(editor.commit())
        // Active IDs on the new device must not inherit another widget's customizations.
        check(prefs(context, MARGINS).edit().clear().commit())
        check(corners.edit().clear().commit())
    }

    fun applyToAllocatedId(context: Context, item: LauncherAppWidgetInfo, oldId: Int) {
        val pending = prefs(context, PENDING_PREFS)
        val key = key(item.id, oldId, item.providerName.flattenToString())
        val serialized = pending.getString(key, null) ?: return
        val values = JSONObject(serialized)
        val margins = IntArray(4) { side ->
            values.optInt("margin$side", PrimeWidgetMargins.INHERIT)
        }
        PrimeWidgetMargins.writeOverrides(context, item.appWidgetId, margins)
        val corners = prefs(context, CORNERS).edit()
        if (values.has("corner")) {
            corners.putInt(item.appWidgetId.toString(), values.getInt("corner").coerceIn(0, 32))
        } else {
            corners.remove(item.appWidgetId.toString())
        }
        check(corners.commit())
        // Keep the row snapshot until the next import: if the process dies before the
        // new widget ID is persisted, the next restore attempt can recover it again.
    }
}
