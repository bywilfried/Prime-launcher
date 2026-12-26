package app.lawnchair.gestures

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HorizontalSwipeFilterTest {
    @Test
    fun rejectsJitterAndVerticalSwipes() {
        assertFalse(HorizontalSwipeFilter.isHorizontalSwipe(2f, 1f, 8f))
        assertFalse(HorizontalSwipeFilter.isHorizontalSwipe(10f, 30f, 8f))
        assertFalse(HorizontalSwipeFilter.isHorizontalSwipe(0f, -30f, 8f))
    }

    @Test
    fun acceptsLeftRightAndDiagonalDockSwipes() {
        assertTrue(HorizontalSwipeFilter.isHorizontalSwipe(20f, 0f, 8f))
        assertTrue(HorizontalSwipeFilter.isHorizontalSwipe(-20f, 25f, 8f))
        assertTrue(HorizontalSwipeFilter.isHorizontalSwipe(20f, -25f, 8f))
    }
}
