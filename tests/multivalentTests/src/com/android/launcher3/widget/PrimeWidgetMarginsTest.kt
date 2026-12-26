package com.android.launcher3.widget

import android.graphics.Point
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.launcher3.celllayout.CellLayoutLayoutParams
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@SmallTest
@RunWith(AndroidJUnit4::class)
class PrimeWidgetMarginsTest {
    @Test
    fun `positive margins retain native scaling`() {
        assertEquals(12, PrimeWidgetMargins.scaleInset(6, 32, 2f))
        assertEquals(6, PrimeWidgetMargins.scaleInset(6, 32, 1f))
        assertEquals(0, PrimeWidgetMargins.scaleInset(6, 32, 0f))
        assertEquals(0, PrimeWidgetMargins.scaleInset(0, 32, 2f))
    }

    @Test
    fun `negative margins expand even with no native spacing`() {
        assertEquals(-32, PrimeWidgetMargins.scaleInset(0, 32, -1f))
        assertEquals(-32, PrimeWidgetMargins.scaleInset(6, 32, -1f))
        assertEquals(-16, PrimeWidgetMargins.scaleInset(6, 32, -0.5f))
        assertEquals(-32, PrimeWidgetMargins.scaleInset(6, 32, -4f))
        assertEquals(-100, PrimeWidgetMargins.clampPercent(-180))
        assertEquals(200, PrimeWidgetMargins.clampPercent(250))
    }

    @Test
    fun `asymmetric overflow expands view without changing grid placement`() {
        val lp = CellLayoutLayoutParams(0, 1, 2, 1)
        lp.setup(50, 40, false, 5, 5, 1f, 1f, Point(0, 0), Rect(-32, -16, 0, 0))
        assertEquals(-32, lp.x)
        assertEquals(24, lp.y)
        assertEquals(132, lp.width)
        assertEquals(56, lp.height)
        assertEquals(0, lp.getCellX())
        assertEquals(1, lp.getCellY())
        assertEquals(2, lp.cellHSpan)
        assertEquals(1, lp.cellVSpan)
    }

    @Test
    fun `large positive margins never produce negative measurement`() {
        val lp = CellLayoutLayoutParams(0, 0, 1, 1)
        lp.setup(10, 10, false, 5, 5, 1f, 1f, Point(0, 0), Rect(12, 12, 12, 12))
        assertEquals(1, lp.width)
        assertEquals(1, lp.height)
    }
}
