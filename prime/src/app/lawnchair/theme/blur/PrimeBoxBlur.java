package app.lawnchair.theme.blur;

/** Edge-clamped sliding-window box pass; the caller alternates axes. */
public final class PrimeBoxBlur {
    private PrimeBoxBlur() {}

    public static void pass(int[] src, int[] dst, int width, int height,
            int radius, boolean horizontal) {
        int length = horizontal ? width : height;
        int lines = horizontal ? height : width;
        int stride = horizontal ? 1 : width;
        int count = 2 * radius + 1;
        for (int line = 0; line < lines; line++) {
            int start = horizontal ? line * width : line;
            int a = 0, r = 0, g = 0, b = 0;
            for (int k = -radius; k <= radius; k++) {
                int p = src[start + clamp(k, length) * stride];
                a += p >>> 24; r += (p >>> 16) & 255;
                g += (p >>> 8) & 255; b += p & 255;
            }
            for (int x = 0; x < length; x++) {
                dst[start + x * stride] = ((a / count) << 24) | ((r / count) << 16)
                        | ((g / count) << 8) | (b / count);
                int old = src[start + clamp(x - radius, length) * stride];
                int next = src[start + clamp(x + radius + 1, length) * stride];
                a += (next >>> 24) - (old >>> 24);
                r += ((next >>> 16) & 255) - ((old >>> 16) & 255);
                g += ((next >>> 8) & 255) - ((old >>> 8) & 255);
                b += (next & 255) - (old & 255);
            }
        }
    }

    private static int clamp(int x, int length) {
        return Math.max(0, Math.min(length - 1, x));
    }
}
