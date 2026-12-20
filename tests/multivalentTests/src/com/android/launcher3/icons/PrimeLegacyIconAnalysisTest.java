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

    @Test
    public void cameraEdgeShadowDoesNotCountAsClippedArtwork() {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, 0xffef2056);
        rect(pixels, 30, 30, 70, 70, LOGO);
        PrimeLegacyIconAnalysis.Tile tile = PrimeLegacyIconAnalysis.detect(pixels, SIZE);
        assertNotNull(tile);
        // Colours from the Samsung Camera audit (the old tolerance rejected by 1).
        assertTrue(tile.isBackground(0xffcb1b49, 0f, .62f));
        assertTrue(tile.isBackground(0xffcb1b49, 230f / 256, 224f / 256));
        assertTrue(!tile.isBackground(0xffcb1b49, .5f, .5f));
        assertTrue(!tile.isBackground(0xff78102b, 0f, .62f));
        assertTrue(!tile.isBackground(LOGO, 0f, .62f));
        assertTrue(!tile.isBackground(0xffcb4960, 0f, .62f));
    }

    @Test
    public void tealNestedTileAcceptsOnlyLocalAntialiasFringe() {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, LOGO);
        rect(pixels, 22, 22, 78, 78, 0xff005765);
        // Exact fringe colours reported by the Sumeria audit.
        pixels[40 * SIZE + 78] = 0xff8fa8ad;
        pixels[21 * SIZE + 40] = 0xff97b9bc;
        pixels[60 * SIZE + 78] = 0xff779599;
        pixels[65 * SIZE + 78] = 0xff779498;
        PrimeLegacyIconAnalysis.Tile tile = PrimeLegacyIconAnalysis.detectNested(pixels, SIZE);
        assertNotNull(tile);
        assertEquals(78, tile.right());
        pixels[40 * SIZE + 81] = 0xff8fa8ad;
        assertNull(PrimeLegacyIconAnalysis.detectNested(pixels, SIZE));
        pixels[40 * SIZE + 81] = LOGO;
        pixels[40 * SIZE + 78] = 0xff202020;
        assertNull(PrimeLegacyIconAnalysis.detectNested(pixels, SIZE));
        pixels[40 * SIZE + 78] = 0xffbc9797;
        assertNull(PrimeLegacyIconAnalysis.detectNested(pixels, SIZE));
    }

    @Test
    public void consistentNestedGreenEdgesAllowMinorLogoOutliers() {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, LOGO);
        int green = 0xff6ba617;
        rect(pixels, 20, 20, 80, 80, green);
        rect(pixels, 30, 40, 70, 57, LOGO);
        // Simulate the small number of coloured edge samples affected by MGEN lettering.
        for (int i = 30; i <= 50; i += 2) {
            pixels[(20 + 59 * 4 / 100) * SIZE + 20 + 59 * i / 100] =
                    i % 4 == 0 ? 0xffd0d050 : 0xffc7ea76;
        }
        var trace = new ArrayList<String>();
        PrimeLegacyIconAnalysis.Tile tile = PrimeLegacyIconAnalysis.detectNested(pixels, SIZE, trace::add);
        assertNotNull(tile);
        assertTrue(trace.contains("accepted minor nested edge outliers"));
        assertTrue(!tile.isBackground(LOGO, .1f, .1f));
        // Larger edge inconsistencies must still be rejected.
        for (int i = 30; i <= 70; i += 2) {
            pixels[(20 + 59 * 8 / 100) * SIZE + 20 + 59 * i / 100] =
                    i % 4 == 0 ? 0xffe05505 : 0xff0529d0;
        }
        assertNull(PrimeLegacyIconAnalysis.detectNested(pixels, SIZE));
    }

    @Test
    public void nestedGreenMatteRemovesBlendedCornerButNotLetters() {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, LOGO);
        int green = 0xff6ba617;
        rect(pixels, 20, 20, 80, 80, green);
        pixels[20 * SIZE + 20] = 0xffd3e3be;
        pixels[20 * SIZE + 21] = 0xffdeebcd;
        pixels[21 * SIZE + 20] = 0xffd3e3be;
        // The same colours in the artwork must not be erased.
        pixels[50 * SIZE + 50] = 0xffd3e3be;
        pixels[50 * SIZE + 20] = LOGO;
        PrimeLegacyIconAnalysis.Tile tile = PrimeLegacyIconAnalysis.detectNested(pixels, SIZE);
        assertNotNull(tile);
        PrimeLegacyIconAnalysis.removeOuterMatte(pixels, SIZE, tile);
        assertEquals(0, pixels[20 * SIZE + 20]);
        assertEquals(0, pixels[20 * SIZE + 21]);
        assertEquals(0, pixels[21 * SIZE + 20]);
        assertEquals(0xffd3e3be, pixels[50 * SIZE + 50]);
        assertEquals(LOGO, pixels[50 * SIZE + 20]);
        assertEquals(green, pixels[20 * SIZE + 22]);
    }

    @Test
    public void nestedTealMatteBandIsCleanedWithoutTouchingShortArtwork() {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, LOGO);
        int teal = 0xff1d6570;
        rect(pixels, 20, 20, 80, 80, teal);
        // Long, pale edge bands from the Sumeria audit.
        rect(pixels, 25, 20, 45, 21, 0xff4b7f85);
        rect(pixels, 45, 20, 65, 21, 0xff98b9bc);
        // A short mark and a white letter touching the edge must survive.
        rect(pixels, 70, 20, 72, 21, 0xff4b7f85);
        rect(pixels, 20, 46, 25, 52, LOGO);
        pixels[50 * SIZE + 50] = 0xff98b9bc;
        PrimeLegacyIconAnalysis.Tile tile = PrimeLegacyIconAnalysis.detectNested(pixels, SIZE);
        assertNotNull(tile);
        assertEquals(40, PrimeLegacyIconAnalysis.cleanNestedEdgeMatte(pixels, SIZE, tile));
        assertEquals(teal, pixels[20 * SIZE + 32]);
        assertEquals(teal, pixels[20 * SIZE + 55]);
        assertEquals(0xff4b7f85, pixels[20 * SIZE + 70]);
        assertEquals(LOGO, pixels[49 * SIZE + 20]);
        assertEquals(0xff98b9bc, pixels[50 * SIZE + 50]);
    }

    @Test
    public void opaqueDarkTexturedTilePreservesDecorativeArtwork() {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, 0xff292a23);
        rect(pixels, 30, 30, 70, 70, LOGO);
        for (int i = 30; i <= 44; i += 2) {
            for (int depth : new int[]{4, 8}) {
                int a = 99 * i / 100, d = 99 * depth / 100;
                pixels[d * SIZE + a] = 0xffb5b5a8;
                pixels[(99 - d) * SIZE + a] = 0xffb5b5a8;
                pixels[a * SIZE + d] = 0xffb5b5a8;
                pixels[a * SIZE + 99 - d] = 0xffb5b5a8;
            }
        }
        PrimeLegacyIconAnalysis.Tile tile = PrimeLegacyIconAnalysis.detect(pixels, SIZE);
        assertNotNull(tile);
        assertTrue(tile.textured());
        assertTrue(tile.isBackground(0xff292a23, .5f, .5f));
        rect(pixels, 0, 0, 15, 15, 0);
        assertNull(PrimeLegacyIconAnalysis.detect(pixels, SIZE));
    }

    @Test
    public void lightMotifTouchingNestedEdgeCanBeCentered() {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, LOGO);
        rect(pixels, 20, 20, 80, 80, 0xff6ba617);
        rect(pixels, 20, 46, 22, 53, LOGO);
        rect(pixels, 26, 43, 65, 58, LOGO);
        PrimeLegacyIconAnalysis.Tile tile = PrimeLegacyIconAnalysis.detectNested(pixels, SIZE);
        assertNotNull(tile);
        float[] offset = PrimeLegacyIconAnalysis.foregroundCenterOffset(pixels, SIZE, tile);
        assertTrue(offset[0] > .03f && offset[0] <= .06f);
        assertTrue(Math.abs(offset[1]) < .02f);
        rect(pixels, 20, 46, 22, 53, 0xff6ba617);
        offset = PrimeLegacyIconAnalysis.foregroundCenterOffset(pixels, SIZE, tile);
        assertTrue(offset[0] == 0f && offset[1] == 0f);
    }

    @Test
    public void gradientCornerMatteUsesDirectColorProjection() {
        int[] pixels = new int[SIZE * SIZE];
        Arrays.fill(pixels, LOGO);
        rect(pixels, 20, 20, 80, 80, 0xff145962);
        pixels[20 * SIZE + 20] = 0xff5f9198;
        pixels[20 * SIZE + 21] = 0xff598e95;
        pixels[21 * SIZE + 20] = 0xff428188;
        pixels[50 * SIZE + 50] = 0xff5f9198;
        PrimeLegacyIconAnalysis.Tile tile = PrimeLegacyIconAnalysis.detectNested(pixels, SIZE);
        assertNotNull(tile);
        PrimeLegacyIconAnalysis.removeOuterMatte(pixels, SIZE, tile);
        assertEquals(0, pixels[20 * SIZE + 20]);
        assertEquals(0, pixels[20 * SIZE + 21]);
        assertEquals(0, pixels[21 * SIZE + 20]);
        assertEquals(0xff5f9198, pixels[50 * SIZE + 50]);
    }

    private static void rect(int[] pixels, int left, int top, int right, int bottom, int color) {
        for (int y = top; y < bottom; y++) {
            Arrays.fill(pixels, y * SIZE + left, y * SIZE + right, color);
        }
    }
}
