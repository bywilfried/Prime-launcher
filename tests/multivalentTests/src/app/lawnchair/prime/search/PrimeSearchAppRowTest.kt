package app.lawnchair.prime.search

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@SmallTest
@RunWith(AndroidJUnit4::class)
class PrimeSearchAppRowTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun measure(row: PrimeSearchAppRow, width: Int, mode: Int = View.MeasureSpec.EXACTLY) {
        row.measure(
            View.MeasureSpec.makeMeasureSpec(width, mode),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        row.layout(0, 0, row.measuredWidth, row.measuredHeight)
    }

    private fun makeRow(columns: Int, count: Int, lines: Int, gravity: Int): PrimeSearchAppRow {
        return PrimeSearchAppRow(context, columns).apply {
            this.gravity = gravity
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(12, 0, 12, 0)
            repeat(count) {
                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(View(context), LinearLayout.LayoutParams(-1, 48))
                    addView(TextView(context).apply {
                        text = "SMS Import / Export"
                        maxLines = lines
                        ellipsize = TextUtils.TruncateAt.END
                        this.gravity = Gravity.CENTER_HORIZONTAL
                    }, LinearLayout.LayoutParams(-1, -2))
                }
                addView(cell, LinearLayout.LayoutParams(-2, -2))
            }
        }
    }

    @Test
    fun fullRowsStayWithinBoundsForThreeToSixColumnsAndBothLabelModes() {
        for (columns in 3..6) {
            for (lines in 1..2) {
                val row = makeRow(columns, columns, lines, Gravity.CENTER_HORIZONTAL)
                measure(row, 317)
                val cellWidth = (317 - 24) / columns
                for (i in 0 until columns) {
                    val cell = row.getChildAt(i) as LinearLayout
                    assertEquals(cellWidth, cell.measuredWidth)
                    assertTrue(cell.left >= row.paddingLeft)
                    assertTrue(cell.right <= row.width - row.paddingRight)
                    assertEquals(cellWidth, cell.getChildAt(1).measuredWidth)
                }
            }
        }
    }

    @Test
    fun partialRowsPreserveSlotsAndAlignmentAfterWidthChanges() {
        for (gravity in listOf(Gravity.START, Gravity.CENTER_HORIZONTAL, Gravity.END)) {
            val row = makeRow(5, 3, 2, gravity)
            for (width in listOf(317, 451, 290)) {
                measure(row, width, View.MeasureSpec.AT_MOST)
                val cellWidth = (width - 24) / 5
                val expectedLeft = when (gravity) {
                    Gravity.START -> 12
                    Gravity.END -> width - 12 - 3 * cellWidth
                    else -> 12 + (width - 24 - 3 * cellWidth) / 2
                }
                assertEquals(width, row.measuredWidth)
                assertEquals(expectedLeft, row.getChildAt(0).left)
                assertEquals(cellWidth, row.getChildAt(2).measuredWidth)
            }
        }
    }
}
