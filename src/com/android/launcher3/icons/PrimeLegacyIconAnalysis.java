package com.android.launcher3.icons;

/** Conservative detection of legacy artwork with a nearly square, solid-colour tile. */
final class PrimeLegacyIconAnalysis {
    private PrimeLegacyIconAnalysis() {}

    record Tile(int left, int top, int right, int bottom, int background) {}

    static Tile detect(int[] pixels, int size) {
        int left = size, top = size, right = 0, bottom = 0, opaque = 0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if ((pixels[y * size + x] >>> 24) < 224) continue;
                left = Math.min(left, x);
                top = Math.min(top, y);
                right = Math.max(right, x + 1);
                bottom = Math.max(bottom, y + 1);
                opaque++;
            }
        }
        int width = right - left, height = bottom - top;
        if (width < size * .72 || height < size * .72
                || Math.min(width, height) < Math.max(width, height) * .94
                || opaque < width * height * .83) return null;

        // Sample four central edge strips, away from rounded corners. All four must agree;
        // a colourful logo on transparency should not qualify as a background tile.
        int inset = Math.max(2, Math.min(width, height) / 25);
        int color = pixels[(top + inset) * size + (left + width / 2)];
        if ((color >>> 24) < 250) return null;
        for (int side = 0; side < 4; side++) {
            int matches = 0, total = 0;
            for (int i = 30; i <= 70; i += 2) {
                for (int depth = inset; depth <= inset * 2; depth += inset) {
                    int x = switch (side) {
                        case 0 -> left + width * i / 100;
                        case 1 -> right - 1 - depth;
                        case 2 -> left + width * i / 100;
                        default -> left + depth;
                    };
                    int y = switch (side) {
                        case 0 -> top + depth;
                        case 1 -> top + height * i / 100;
                        case 2 -> bottom - 1 - depth;
                        default -> top + height * i / 100;
                    };
                    int p = pixels[y * size + x];
                    if ((p >>> 24) >= 240 && nearColor(p, color, 30)) matches++;
                    total++;
                }
            }
            if (matches < total * .95) return null;
        }
        // Reject uniform shapes (e.g. a single-colour circular glyph).
        int contrast = 0;
        for (int y = top + height / 5; y < bottom - height / 5; y++) {
            for (int x = left + width / 5; x < right - width / 5; x++) {
                int p = pixels[y * size + x];
                if ((p >>> 24) >= 224 && !nearColor(p, color, 45)) contrast++;
            }
        }
        if (contrast < width * height * .012) return null;
        return new Tile(left, top, right, bottom, color | 0xff000000);
    }

    static boolean nearColor(int a, int b, int tolerance) {
        return Math.abs(((a >> 16) & 255) - ((b >> 16) & 255)) <= tolerance
                && Math.abs(((a >> 8) & 255) - ((b >> 8) & 255)) <= tolerance
                && Math.abs((a & 255) - (b & 255)) <= tolerance;
    }
}
