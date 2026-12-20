package com.android.launcher3.icons;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.ArrayList;

import org.junit.Test;

public class PrimeLegacyIconAnalysisTest {
    private static final int SIZE = 100;
    private static final int BG = 0xffc83655;
    private static final int LOGO = 0xffffffff;

    @Test
    public void solidTileIsDetected() {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, BG);
        rect(pixels, 30, 30, 70, 70, LOGO);
        PrimeLegacyIconAnalysis.Tile tile = PrimeLegacyIconAnalysis.detect(pixels, SIZE);
        assertNotNull(tile);
        assertEquals(BG, tile.background());
    }

    @Test
    public void roundedTileWithPaddingIsDetected() {
        int[] pixels = new int[SIZE * SIZE];
        rect(pixels, 8, 15, 92, 85, BG);
        rect(pixels, 15, 8, 85, 92, BG);
        rect(pixels, 30, 30, 70, 70, LOGO);
        PrimeLegacyIconAnalysis.Tile tile = PrimeLegacyIconAnalysis.detect(pixels, SIZE);
        assertNotNull(tile);
        assertEquals(8, tile.left());
        assertEquals(92, tile.right());
    }

    @Test
    public void transparentLogoIsNotDetected() {
        int[] pixels = new int[SIZE * SIZE];
        rect(pixels, 10, 40, 90, 60, LOGO);
        rect(pixels, 40, 10, 60, 90, LOGO);
        assertNull(PrimeLegacyIconAnalysis.detect(pixels, SIZE));
    }

    @Test
    public void multicoloredEdgesAreNotDetected() {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, BG);
        rect(pixels, 0, 0, 50, SIZE, 0xff2444cc);
        assertNull(PrimeLegacyIconAnalysis.detect(pixels, SIZE));
    }

    @Test
    public void circularLogoIsNotDetected() {
        int[] pixels = new int[SIZE * SIZE];
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                if (Math.hypot(x - 49.5, y - 49.5) <= 48) pixels[y * SIZE + x] = BG;
            }
        }
        rect(pixels, 30, 30, 70, 70, LOGO);
        assertNull(PrimeLegacyIconAnalysis.detect(pixels, SIZE));
    }

    @Test
    public void gradientTileIsDetected() {
        int[] pixels = new int[SIZE * SIZE];
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                pixels[y * SIZE + x] = 0xffb00055 | ((20 + y) << 8);
            }
        }
        rect(pixels, 30, 30, 70, 70, LOGO);
        PrimeLegacyIconAnalysis.Tile tile = PrimeLegacyIconAnalysis.detect(pixels, SIZE);
        assertNotNull(tile);
        assertTrue(tile.isBackground(pixels[3 * SIZE + 2], .02f, .03f));
        assertTrue(!tile.isBackground(LOGO, .1f, .1f));
    }

    @Test
    public void nestedSquareIsDetectedWithoutRemovingWhiteLettering() {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, LOGO);
        rect(pixels, 20, 20, 80, 80, 0xff73ac20);
        rect(pixels, 20, 47, 60, 53, LOGO);
        PrimeLegacyIconAnalysis.Tile tile = PrimeLegacyIconAnalysis.detectNested(pixels, SIZE);
        assertNotNull(tile);
        assertEquals(20, tile.left());
        assertEquals(80, tile.right());
        PrimeLegacyIconAnalysis.removeOuterMatte(pixels, SIZE, tile);
        assertEquals(LOGO, pixels[50 * SIZE + 20]);
        assertEquals(LOGO, pixels[50 * SIZE + 40]);
    }

    @Test
    public void nestedTwoToneSquareIsDetected() {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, LOGO);
        for (int y = 22; y < 78; y++) {
            for (int x = 22; x < 78; x++) {
                pixels[y * SIZE + x] = x > y ? 0xff167d84 : 0xff003c43;
            }
        }
        PrimeLegacyIconAnalysis.Tile tile = PrimeLegacyIconAnalysis.detectNested(pixels, SIZE);
        assertNotNull(tile);
        assertTrue(tile.isBackground(0xff167d84, .9f, .1f));
        assertTrue(tile.isBackground(0xff003c43, .1f, .9f));
    }

    @Test
    public void embeddedCircleIsNotATile() {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, LOGO);
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                if (Math.hypot(x - 49.5, y - 49.5) <= 29) pixels[y * SIZE + x] = BG;
            }
        }
        assertNull(PrimeLegacyIconAnalysis.detectNested(pixels, SIZE));
    }

    @Test
    public void nestedTileWithOutsideTextIsNotDetected() {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, LOGO);
        rect(pixels, 20, 20, 80, 80, BG);
        rect(pixels, 30, 85, 70, 90, 0xff000000);
        assertNull(PrimeLegacyIconAnalysis.detectNested(pixels, SIZE));
    }

    @Test
    public void nestedRoundedCornersRemoveOnlyOutsideMatte() {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, LOGO);
        rect(pixels, 20, 26, 80, 74, BG);
        rect(pixels, 26, 20, 74, 80, BG);
        rect(pixels, 40, 40, 60, 60, LOGO);
        PrimeLegacyIconAnalysis.Tile tile = PrimeLegacyIconAnalysis.detectNested(pixels, SIZE);
        assertNotNull(tile);
        PrimeLegacyIconAnalysis.removeOuterMatte(pixels, SIZE, tile);
        assertEquals(0, pixels[20 * SIZE + 20]);
        assertEquals(LOGO, pixels[50 * SIZE + 50]);
    }

    @Test
    public void auditReportsRejectionWithoutChangingDecision() {
        int[] pixels = new int[SIZE * SIZE];
        rect(pixels, 10, 40, 90, 60, LOGO);
        var trace = new ArrayList<String>();
        assertNull(PrimeLegacyIconAnalysis.detect(pixels, SIZE, trace::add));
        assertTrue(trace.stream().anyMatch(line -> line.contains("legacy bounds=")));
        assertTrue(trace.stream().anyMatch(line -> line.contains("reject:")));
    }

    private static void rect(int[] pixels, int left, int top, int right, int bottom, int color) {
        for (int y = top; y < bottom; y++) {
            Arrays.fill(pixels, y * SIZE + left, y * SIZE + right, color);
        }
    }
}
