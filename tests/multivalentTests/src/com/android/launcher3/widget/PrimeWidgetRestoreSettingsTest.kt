package com.android.launcher3.widget

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import app.lawnchair.backup.PrimeWidgetRestoreSettings
import com.android.launcher3.LauncherSettings.Favorites
import com.android.launcher3.model.data.LauncherAppWidgetInfo
import com.android.launcher3.util.SandboxApplication
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@SmallTest
@RunWith(AndroidJUnit4::class)
class PrimeWidgetRestoreSettingsTest {
    @get:Rule val context = SandboxApplication()

    @Test
    fun widgetOverridesSurviveHostIdCollisionAndDelayedRestore() {
        val file = File.createTempFile("prime-widget-test", ".db", context.cacheDir)
        val provider = ComponentName("test.provider", "test.provider.Widget")
        val first = intArrayOf(-25, PrimeWidgetMargins.INHERIT, 100, 0)
        val second = intArrayOf(50, 25, -100, 200)
        val corners = context.getSharedPreferences("prime_widget_corners", Context.MODE_PRIVATE)
        val pending = PrimeWidgetRestoreSettings
        try {
            pending.clearForImport(context)
            SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
                Favorites.addTableToDb(db, 0, false)
                for ((row, oldId) in listOf(1 to 10, 2 to 11)) {
                    db.insertOrThrow(Favorites.TABLE_NAME, null, ContentValues().apply {
                        put(Favorites._ID, row)
                        put(Favorites.ITEM_TYPE, Favorites.ITEM_TYPE_APPWIDGET)
                        put(Favorites.APPWIDGET_ID, oldId)
                        put(Favorites.APPWIDGET_PROVIDER, provider.flattenToString())
                    })
                }
            }
            PrimeWidgetMargins.writeOverrides(context, 10, first)
            PrimeWidgetMargins.writeOverrides(context, 11, second)
            corners.edit().putInt("10", 0).putInt("11", 23).commit()
            pending.snapshot(context, file)
            // Widget #1 gets the old ID of widget #2; the latter is installed much later.
            val firstItem = LauncherAppWidgetInfo(11, provider).apply { id = 1 }
            pending.applyToAllocatedId(context, firstItem, 10)
            assertArrayEquals(first, PrimeWidgetMargins.readOverrides(context, 11))
            assertEquals(0, corners.getInt("11", -1))
            val secondItem = LauncherAppWidgetInfo(12, provider).apply { id = 2 }
            pending.applyToAllocatedId(context, secondItem, 11)
            assertArrayEquals(second, PrimeWidgetMargins.readOverrides(context, 12))
            assertEquals(23, corners.getInt("12", -1))
        } finally {
            pending.clearForImport(context)
            file.delete()
        }
    }
}
