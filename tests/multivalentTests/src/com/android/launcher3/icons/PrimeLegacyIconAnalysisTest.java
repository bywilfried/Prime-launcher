package com.android.launcher3.icons;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import java.util.Arrays;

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

    private static void rect(int[] pixels, int left, int top, int right, int bottom, int color) {
        for (int y = top; y < bottom; y++) {
            Arrays.fill(pixels, y * SIZE + left, y * SIZE + right, color);
        }
    }
}
