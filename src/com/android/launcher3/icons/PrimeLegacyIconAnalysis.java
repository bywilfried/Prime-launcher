package com.android.launcher3.icons;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/** Conservative detection of full-bleed tiles, including tiles embedded in a white icon. */
final class PrimeLegacyIconAnalysis {
    private PrimeLegacyIconAnalysis() {}

    record Tile(int left, int top, int right, int bottom, int background,
            int topColor, int rightColor, int bottomColor, int leftColor,
            int[] palette, int[] corners, boolean nested) {
        int colorAt(float x, float y) {
            if (palette != null) {
                return corners[(y >= .5f ? 2 : 0) + (x >= .5f ? 1 : 0)];
            }
            int color = 0xff000000;
            for (int shift = 0; shift <= 16; shift += 8) {
                float center = (((topColor >> shift) & 255) + ((bottomColor >> shift) & 255)
                        + ((leftColor >> shift) & 255) + ((rightColor >> shift) & 255)) / 4f;
                float dx = (((rightColor >> shift) & 255) - ((leftColor >> shift) & 255)) / .88f;
                float dy = (((bottomColor >> shift) & 255) - ((topColor >> shift) & 255)) / .88f;
                int value = Math.max(0, Math.min(255,
                        Math.round(center + dx * (x - .5f) + dy * (y - .5f))));
                color |= value << shift;
            }
            return color;
        }

        boolean isBackground(int color, float x, float y) {
            if (palette != null) {
                // A two-tone tile can have a hard diagonal. Only allow the actual edge
                // colours to be clipped, not unrelated artwork.
                for (int c : palette) if (nearColor(color, c, 32)) return true;
                return false;
            }
            int expected = colorAt(x, y);
            if (nearColor(color, expected, 35)) return true;
            // Pre-rounded legacy tiles may include a shallow, same-hue edge shadow.
            // Never use this exception for interior artwork or for another hue.
            return !nested && (x <= .20f || x >= .80f || y <= .20f || y >= .80f)
                    && subtleEdgeShadow(color, expected);
        }
    }

    static Tile detect(int[] pixels, int size) {
        return detect(pixels, size, null);
    }

    static Tile detect(int[] pixels, int size, Consumer<String> trace) {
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
        log(trace, "legacy bounds=" + left + "," + top + "-" + right + "," + bottom
                + " opaque=" + opaque + "/" + (width * height));
        if (width < size * .72 || height < size * .72
                || Math.min(width, height) < Math.max(width, height) * .94
                || opaque < width * height * .83) return reject(trace, "legacy geometry/coverage");
        return analyze(pixels, size, left, top, right, bottom, false, trace);
    }

    /** Find a distinct, centred, coloured square/squircle on an otherwise neutral white tile. */
    static Tile detectNested(int[] pixels, int size) {
        return detectNested(pixels, size, null);
    }

    static Tile detectNested(int[] pixels, int size, Consumer<String> trace) {
        int left = size, top = size, right = 0, bottom = 0, colored = 0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (!chromatic(pixels[y * size + x])) continue;
                left = Math.min(left, x);
                top = Math.min(top, y);
                right = Math.max(right, x + 1);
                bottom = Math.max(bottom, y + 1);
                colored++;
            }
        }
        int width = right - left, height = bottom - top;
        log(trace, "nested bounds=" + left + "," + top + "-" + right + "," + bottom
                + " colored=" + colored + "/" + (width * height));
        if (width < size * .43 || height < size * .43
                || width > size * .78 || height > size * .78
                || Math.min(width, height) < Math.max(width, height) * .91
                || Math.abs(left + right - size) > size * .10
                || Math.abs(top + bottom - size) > size * .10
                || colored < width * height * .68) return reject(trace, "nested geometry/coverage");

        // A circle (e.g. Google or Spotify) is not an embedded tile. Require all corner
        // samples to be coloured, plus a clean, light outside border on all four sides.
        for (int yy : new int[]{14, 86}) {
            for (int xx : new int[]{14, 86}) {
                if (!chromatic(sample(pixels, size, left, top, width, height, xx, yy))) return reject(trace, "nested non-coloured corner " + xx + "," + yy);
            }
        }
        int gap = Math.max(2, size / 30);
        if (left < gap || top < gap || right + gap > size || bottom + gap > size) return reject(trace, "nested missing margin");
        for (int i = 30; i <= 70; i += 5) {
            int x = left + width * i / 100;
            int y = top + height * i / 100;
            if (!lightNeutral(pixels[(top - gap) * size + x])
                    || !lightNeutral(pixels[(bottom + gap - 1) * size + x])
                    || !lightNeutral(pixels[y * size + left - gap])
                    || !lightNeutral(pixels[y * size + right + gap - 1])) return reject(trace, "nested non-white margin at " + i);
        }
        // Do not discard black text or any other meaningful artwork outside the inner tile.
        int outsideCount = 0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (x >= left && x < right && y >= top && y < bottom) continue;
                int p = pixels[y * size + x];
                if ((p >>> 24) >= 224 && !neutralShadow(p)
                        && !nestedFringe(pixels, size, x, y, left, top, right, bottom)) {
                    if (trace == null) return null;
                    if (outsideCount < 8) log(trace, "nested outside artwork at " + x + "," + y
                            + " color=" + Integer.toHexString(p));
                    outsideCount++;
                }
            }
        }
        if (outsideCount > 0) return reject(trace, "nested outside artwork pixels=" + outsideCount);
        return analyze(pixels, size, left, top, right, bottom, true, trace);
    }

    private static Tile analyze(int[] pixels, int size, int l, int t, int r, int b,
            boolean nested, Consumer<String> trace) {
        int w = r - l, h = b - t;
        int top = edgeMedian(pixels, size, l, t, w, h, 0, nested);
        int right = edgeMedian(pixels, size, l, t, w, h, 1, nested);
        int bottom = edgeMedian(pixels, size, l, t, w, h, 2, nested);
        int left = edgeMedian(pixels, size, l, t, w, h, 3, nested);
        if (top == 0 || right == 0 || bottom == 0 || left == 0) return reject(trace, "invalid edge medians");
        log(trace, "edge colors=" + Integer.toHexString(top) + "," + Integer.toHexString(right) + "," + Integer.toHexString(bottom) + "," + Integer.toHexString(left));
        int[] corners = {
            sample(pixels, size, l, t, w, h, 14, 14),
            sample(pixels, size, l, t, w, h, 86, 14),
            sample(pixels, size, l, t, w, h, 14, 86),
            sample(pixels, size, l, t, w, h, 86, 86)
        };
        Tile gradient = new Tile(l, t, r, b, top | 0xff000000,
                top, right, bottom, left, null, corners, nested);
        List<Integer> edges = new ArrayList<>();
        int matches = 0, total = 0;
        for (int side = 0; side < 4; side++) {
            int sideMatches = 0, sideTotal = 0, valid = 0;
            for (int i = 30; i <= 70; i += 2) {
                for (int depth : new int[]{4, 8}) {
                    int x = switch (side) {
                        case 0, 2 -> i;
                        case 1 -> 100 - depth;
                        default -> depth;
                    };
                    int y = switch (side) {
                        case 0 -> depth;
                        case 2 -> 100 - depth;
                        default -> i;
                    };
                    int p = sample(pixels, size, l, t, w, h, x, y);
                    sideTotal++;
                    if ((p >>> 24) < 240 || (nested && !chromatic(p))) continue;
                    valid++;
                    edges.add(p);
                    if (nearColor(p, gradient.colorAt(x / 100f, y / 100f), 30)) sideMatches++;
                }
            }
            if (valid < sideTotal * (nested ? .70 : .95)) return reject(trace, "edge coverage side=" + side + " valid=" + valid + "/" + sideTotal);
            matches += sideMatches;
            total += valid;
        }
        log(trace, "gradient matches=" + matches + "/" + total);
        Tile tile = gradient;
        // An embedded tile with four consistent edge medians may have lettering
        // close to an edge. Ignore a small number of samples, not the artwork itself:
        // the final mask check still guards every pixel that would be clipped.
        boolean consistentNestedEdges = nested && nearColor(top, right, 20)
                && nearColor(top, bottom, 20) && nearColor(top, left, 20)
                && nearColor(right, bottom, 20) && nearColor(right, left, 20)
                && nearColor(bottom, left, 20);
        double minimumMatch = consistentNestedEdges ? .92 : .95;
        if (consistentNestedEdges && matches >= total * minimumMatch && matches < total * .95) {
            log(trace, "accepted minor nested edge outliers");
        }
        if (matches < total * minimumMatch) {
            // Only a positively identified inner tile may use two-tone backgrounds.
            // Never interpret arbitrary multicoloured outer edges as a legacy background.
            if (!nested) return reject(trace, "legacy gradient mismatch");
            List<Integer> palette = new ArrayList<>();
            for (int p : edges) {
                if (palette.stream().noneMatch(c -> nearColor(c, p, 30))) palette.add(p);
                if (palette.size() > 2) return reject(trace, "nested more than two edge colors");
            }
            if (palette.size() != 2) return reject(trace, "nested invalid palette size");
            tile = new Tile(l, t, r, b, top | 0xff000000, top, right, bottom, left,
                    palette.stream().mapToInt(Integer::intValue).toArray(), corners, true);
            for (int i = 0; i < corners.length; i++) {
                if (!tile.isBackground(corners[i], 0, 0)) return reject(trace, "nested corner outside palette " + i);
            }
        }

        if (!nested) {
            // A flat or gradient-filled shape without any separate artwork is ambiguous.
            int contrast = 0;
            for (int y = t + h / 5; y < b - h / 5; y++) {
                for (int x = l + w / 5; x < r - w / 5; x++) {
                    int p = pixels[y * size + x];
                    if ((p >>> 24) >= 224 && !nearColor(p,
                            tile.colorAt((x - l) / (float) w, (y - t) / (float) h), 45)) {
                        contrast++;
                    }
                }
            }
            if (contrast < w * h * .012) return reject(trace, "legacy contrast=" + contrast);
        }
        log(trace, "candidate accepted nested=" + nested + " twoTone=" + (tile.palette() != null));
        return tile;
    }

    private static void log(Consumer<String> trace, String message) {
        if (trace != null) trace.accept(message);
    }

    private static Tile reject(Consumer<String> trace, String reason) {
        log(trace, "reject: " + reason);
        return null;
    }

    /**
     * Remove only neutral matte and its blended edge pixels connected to the
     * outside corners of an embedded tile, keeping
     * interior white lettering untouched. The caller fills transparent corners from the
     * detected background model before applying the selected mask.
     */
    static void removeOuterMatte(int[] pixels, int size, Tile tile) {
        if (!tile.nested()) return;
        int w = tile.right() - tile.left(), h = tile.bottom() - tile.top();
        int[] queue = new int[w * h];
        boolean[] visited = new boolean[w * h];
        int head = 0, tail = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (x != 0 && y != 0 && x != w - 1 && y != h - 1) continue;
                if (!inCorner(x, y, w, h)) continue;
                int i = y * w + x;
                if (cornerMatte(pixels[(tile.top() + y) * size + tile.left() + x], tile, x, y, w, h)) {
                    queue[tail++] = i;
                    visited[i] = true;
                }
            }
        }
        while (head < tail) {
            int i = queue[head++], x = i % w, y = i / w;
            pixels[(tile.top() + y) * size + tile.left() + x] = 0;
            for (int j : new int[]{x > 0 ? i - 1 : -1, x < w - 1 ? i + 1 : -1,
                    y > 0 ? i - w : -1, y < h - 1 ? i + w : -1}) {
                if (j < 0 || visited[j] || !inCorner(j % w, j / w, w, h)) continue;
                visited[j] = true;
                if (cornerMatte(pixels[(tile.top() + j / w) * size + tile.left() + j % w],
                        tile, j % w, j / w, w, h)) {
                    queue[tail++] = j;
                }
            }
        }
    }

    /**
     * Remove long, light-matte antialias bands at the boundary of an embedded tile.
     * A short run (for example a letter touching an edge) is not sufficient evidence.
     * Compare against actual nearby interior paint, not a global colour assumption.
     */
    static int cleanNestedEdgeMatte(int[] pixels, int size, Tile tile) {
        if (!tile.nested()) return 0;
        int w = tile.right() - tile.left(), h = tile.bottom() - tile.top();
        int band = Math.max(1, Math.min(w, h) / 64);
        int[] original = pixels.clone();
        int cleaned = 0;
        for (int side = 0; side < 4; side++) {
            boolean horizontal = side == 0 || side == 2;
            int length = horizontal ? w : h;
            int cross = horizontal ? h : w;
            int step = Math.max(3, band * 3);
            int minRun = Math.max(6, length / 12);
            for (int depth = 0; depth < band; depth++) {
                int runStart = -1;
                int[] replacements = new int[length];
                for (int i = 0; i <= length; i++) {
                    if (i < length) {
                        int at = tileEdgeIndex(tile, size, side, i, depth);
                        int reference = tileEdgeIndex(tile, size, side, i,
                                Math.min(cross - 1, depth + step));
                        int p = original[at], q = original[reference];
                        int x = horizontal ? i : side == 1 ? w - 1 - depth : depth;
                        int y = horizontal ? side == 2 ? h - 1 - depth : depth : i;
                        int expected = tile.colorAt(x / (float) Math.max(1, w - 1),
                                y / (float) Math.max(1, h - 1));
                        if ((p >>> 24) >= 224 && nearColor(q, expected, 40)
                                && !nearColor(p, q, 20) && matteBlend(p, q, 155)) {
                            replacements[i] = q;
                            if (runStart < 0) runStart = i;
                            continue;
                        }
                    }
                    if (runStart >= 0 && i - runStart >= minRun) {
                        for (int j = runStart; j < i; j++) {
                            int at = tileEdgeIndex(tile, size, side, j, depth);
                            if (pixels[at] == original[at]) {
                                pixels[at] = replacements[j];
                                cleaned++;
                            }
                        }
                    }
                    runStart = -1;
                }
            }
        }
        return cleaned;
    }

    private static int tileEdgeIndex(Tile tile, int size, int side, int along, int depth) {
        int x = switch (side) {
            case 0, 2 -> tile.left() + along;
            case 1 -> tile.right() - 1 - depth;
            default -> tile.left() + depth;
        };
        int y = switch (side) {
            case 0 -> tile.top() + depth;
            case 2 -> tile.bottom() - 1 - depth;
            default -> tile.top() + along;
        };
        return y * size + x;
    }

    private static boolean cornerMatte(int color, Tile tile, int x, int y, int w, int h) {
        if (neutralShadow(color)) return true;
        int expected = tile.colorAt(x / (float) Math.max(1, w - 1),
                y / (float) Math.max(1, h - 1));
        return !nearColor(color, expected, 35) && matteBlend(color, expected, 190);
    }

    private static boolean inCorner(int x, int y, int w, int h) {
        double dx = Math.min(x, w - 1 - x) / (double) w;
        double dy = Math.min(y, h - 1 - y) / (double) h;
        return dx < .25 && dy < .25 && Math.hypot(.25 - dx, .25 - dy) >= .25;
    }

    private static int edgeMedian(int[] pixels, int size, int l, int t, int w, int h,
            int side, boolean nested) {
        int[][] channels = new int[3][21];
        int n = 0;
        for (int i = 30; i <= 70; i += 2) {
            int x = switch (side) { case 0, 2 -> i; case 1 -> 94; default -> 6; };
            int y = switch (side) { case 0 -> 6; case 2 -> 94; default -> i; };
            int p = sample(pixels, size, l, t, w, h, x, y);
            if ((p >>> 24) < 240 || (nested && !chromatic(p))) continue;
            for (int c = 0; c < 3; c++) channels[c][n] = (p >> (c * 8)) & 255;
            n++;
        }
        if (n < (nested ? 14 : 16)) return 0;
        int result = 0xff000000;
        for (int c = 0; c < 3; c++) {
            Arrays.sort(channels[c], 0, n);
            result |= channels[c][n / 2] << (c * 8);
        }
        return result;
    }

    private static int sample(int[] pixels, int size, int l, int t, int w, int h, int x, int y) {
        return pixels[(t + (h - 1) * y / 100) * size + l + (w - 1) * x / 100];
    }

    private static boolean chromatic(int color) {
        int r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
        return (color >>> 24) >= 224 && Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) >= 40;
    }

    /** A shallow darkening of the same chromatic paint, not a second foreground colour. */
    private static boolean subtleEdgeShadow(int color, int expected) {
        if (!chromatic(expected) || !chromatic(color)) return false;
        int dot = 0, norm = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            int a = (color >> shift) & 255, b = (expected >> shift) & 255;
            dot += a * b;
            norm += b * b;
        }
        float factor = dot / (float) norm;
        if (factor < .80f || factor > 1f) return false;
        for (int shift = 0; shift <= 16; shift += 8) {
            if (Math.abs(((color >> shift) & 255)
                    - ((expected >> shift) & 255) * factor) > 10) return false;
        }
        return true;
    }

    /** Accept only faint, local blends between a tile edge and its neutral matte. */
    private static boolean nestedFringe(int[] pixels, int size, int x, int y,
            int l, int t, int r, int b) {
        int p = pixels[y * size + x];
        // A darkened white matte can be below an arbitrary RGB brightness cutoff.
        // Instead require a local colour blend with a genuinely light neutral matte.
        if (chromatic(p)) return false;
        int cx = Math.max(l, Math.min(r - 1, x));
        int cy = Math.max(t, Math.min(b - 1, y));
        int radius = Math.max(1, size / 64);
        if (Math.max(Math.abs(x - cx), Math.abs(y - cy)) > radius) return false;
        // A genuine antialias fringe shares the local tile colour's channel
        // differences, reduced by mixing with a light neutral background.
        for (int yy = Math.max(t, cy - radius); yy <= Math.min(b - 1, cy + radius); yy++) {
            for (int xx = Math.max(l, cx - radius); xx <= Math.min(r - 1, cx + radius); xx++) {
                if (matteBlend(p, pixels[yy * size + xx], 155)) return true;
            }
        }
        return false;
    }

    /** Solve for the mixture of the tile colour with a light, neutral matte. */
    private static boolean matteBlend(int p, int q, int minimumMatte) {
        if (!chromatic(q)) return false;
        int pr = (p >> 16) & 255, pg = (p >> 8) & 255, pb = p & 255;
        int qr = (q >> 16) & 255, qg = (q >> 8) & 255, qb = q & 255;
        int dr = qr - qb, dg = qg - qb;
        float mix = ((pr - pb) * dr + (pg - pb) * dg) / (float) (dr * dr + dg * dg);
        if (mix < .05f || mix > .85f) return false;
        float matte = (pb - mix * qb) / (1 - mix);
        if (matte < minimumMatte || matte > 265) return false;
        return Math.abs(pr - (mix * qr + (1 - mix) * matte)) <= 10
                && Math.abs(pg - (mix * qg + (1 - mix) * matte)) <= 10;
    }

    private static boolean lightNeutral(int color) {
        return (color >>> 24) >= 240 && nearColor(color, 0xffffffff, 42);
    }

    private static boolean neutralShadow(int color) {
        int r = (color >> 16) & 255, g = (color >> 8) & 255, b = color & 255;
        return (color >>> 24) < 224 || (Math.min(r, Math.min(g, b)) >= 145
                && Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) < 36);
    }

    static boolean nearColor(int a, int b, int tolerance) {
        return Math.abs(((a >> 16) & 255) - ((b >> 16) & 255)) <= tolerance
                && Math.abs(((a >> 8) & 255) - ((b >> 8) & 255)) <= tolerance
                && Math.abs((a & 255) - (b & 255)) <= tolerance;
    }
}
