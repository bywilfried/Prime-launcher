package com.android.launcher3.icons;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class PrimeShortcutArtworkTest {
    private static final int SIZE = 100;
    private static final int ORANGE = 0xfff56d20;
    private static final int BLUE = 0xff154a99;

    @Test
    public void opaquePhotoPreservesArtwork() {
        int[] pixels = new int[SIZE * SIZE];
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                pixels[y * SIZE + x] = 0xff000000 | (x << 16) | (y << 8) | 50;
            }
        }
        PrimeShortcutArtwork.Tile tile =
                PrimeShortcutArtwork.INSTANCE.fullBleedPixels(pixels, SIZE);
        assertNotNull(tile);
        assertEquals(SIZE, tile.getWidth());
        assertEquals(SIZE, tile.getHeight());
        assertArrayEquals(pixels, tile.getPixels());
    }

    @Test
    public void roundedTileFillsCornersWithoutWhiteMatte() {
        int[] pixels = new int[SIZE * SIZE];
        for (int y = 2; y < 98; y++) {
            for (int x = 2; x < 98; x++) {
                int dx = Math.min(x - 2, 97 - x);
                int dy = Math.min(y - 2, 97 - y);
                if (dx + dy >= 10) {
                    pixels[y * SIZE + x] = (x > 40 && x < 60 && y > 40 && y < 60)
                            ? BLUE : ORANGE;
                }
            }
        }
        int[] original = pixels.clone();
        PrimeShortcutArtwork.Tile tile =
                PrimeShortcutArtwork.INSTANCE.fullBleedPixels(pixels, SIZE);
        assertNotNull(tile);
        assertEquals(96, tile.getWidth());
        assertEquals(96, tile.getHeight());
        assertEquals(ORANGE, tile.getPixels()[0]);
        assertEquals(BLUE, tile.getPixels()[48 * 96 + 48]);
        for (int color : tile.getPixels()) {
            assertEquals(255, color >>> 24);
        }
        assertArrayEquals(original, pixels);
    }

    @Test
    public void circularLogoAndSparseGlyphAreNotStretched() {
        int[] circle = new int[SIZE * SIZE];
        int[] glyph = new int[SIZE * SIZE];
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                if ((x - 50) * (x - 50) + (y - 50) * (y - 50) <= 48 * 48) {
                    circle[y * SIZE + x] = BLUE;
                }
                if (x >= 45 && x < 55 || y >= 45 && y < 55) {
                    glyph[y * SIZE + x] = BLUE;
                }
            }
        }
        assertNull(PrimeShortcutArtwork.INSTANCE.fullBleedPixels(circle, SIZE));
        assertNull(PrimeShortcutArtwork.INSTANCE.fullBleedPixels(glyph, SIZE));
    }
}
