package app.lawnchair.gestures

import org.junit.Assert.assertEquals
import org.junit.Test

class PrimeTiltControllerTest {
    @Test
    fun sustainedTiltMovesOnlyOnceUntilNeutral() {
        val detector = TiltPageDetector()
        assertEquals(0, detector.update(0.5f, 0.5f, 0L))
        assertEquals(0, detector.update(0.5f, 0.5f, 119L))
        assertEquals(1, detector.update(0.5f, 0.5f, 120L))
        assertEquals(0, detector.update(0.5f, 0.5f, 1000L))
        assertEquals(0, detector.update(0f, 0.5f, 1010L))
        assertEquals(0, detector.update(-0.5f, 0.5f, 1020L))
        assertEquals(-1, detector.update(-0.5f, 0.5f, 1140L))
    }

    @Test
    fun sensitivityAndCooldownPreventAccidentalMovement() {
        val detector = TiltPageDetector()
        assertEquals(0, detector.update(0.3f, 0f, 0L))
        assertEquals(0, detector.update(0.3f, 0f, 150L))
        assertEquals(0, detector.update(0.3f, 1f, 200L))
        assertEquals(1, detector.update(0.3f, 1f, 320L))
        assertEquals(0, detector.update(0f, 1f, 330L))
        assertEquals(0, detector.update(-0.6f, 1f, 400L))
        assertEquals(0, detector.update(-0.6f, 1f, 1000L))
        assertEquals(0, detector.update(-0.6f, 1f, 1020L))
        assertEquals(-1, detector.update(-0.6f, 1f, 1140L))
    }
}
