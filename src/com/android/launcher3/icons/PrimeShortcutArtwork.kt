package com.android.launcher3.icons

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.Drawable

/** Recognises dense square shortcut artwork, never ordinary sparse glyphs or circular logos. */
object PrimeShortcutArtwork {
    private const val SAMPLE_SIZE = 192

    fun fullBleedBitmap(drawable: Drawable): Bitmap? {
        val width = drawable.intrinsicWidth
        val height = drawable.intrinsicHeight
        if (width <= 0 || height <= 0 || minOf(width, height) < maxOf(width, height) * .94f) return null
        val bitmap = Bitmap.createBitmap(SAMPLE_SIZE, SAMPLE_SIZE, Bitmap.Config.ARGB_8888)
        val oldBounds = Rect(drawable.bounds)
        return try {
            drawable.setBounds(0, 0, SAMPLE_SIZE, SAMPLE_SIZE)
            drawable.draw(Canvas(bitmap))
            val pixels = IntArray(SAMPLE_SIZE * SAMPLE_SIZE)
            bitmap.getPixels(pixels, 0, SAMPLE_SIZE, 0, 0, SAMPLE_SIZE, SAMPLE_SIZE)
            val tile = fullBleedPixels(pixels, SAMPLE_SIZE) ?: return null
            Bitmap.createBitmap(tile.pixels, tile.width, tile.height, Bitmap.Config.ARGB_8888)
        } finally {
            drawable.setBounds(oldBounds)
            bitmap.recycle()
        }
    }

    data class Tile(val pixels: IntArray, val width: Int, val height: Int)

    /** Crop only empty outer padding; extend opaque edge pixels into rounded transparent corners. */
    fun fullBleedPixels(pixels: IntArray, size: Int): Tile? {
        if (size <= 0 || pixels.size.toLong() != size.toLong() * size) return null
        fun opaque(pixel: Int): Boolean = (pixel ushr 24) >= 224
        var left = size
        var top = size
        var right = 0
        var bottom = 0
        var count = 0
        for (y in 0 until size) for (x in 0 until size) {
            if (!opaque(pixels[y * size + x])) continue
            left = minOf(left, x)
            top = minOf(top, y)
            right = maxOf(right, x + 1)
            bottom = maxOf(bottom, y + 1)
            count++
        }
        val width = right - left
        val height = bottom - top
        if (width < size * .72f || height < size * .72f ||
            minOf(width, height) < maxOf(width, height) * .94f ||
            count < width * height * .83f ||
            kotlin.math.abs(left + right - size) > size * .12f ||
            kotlin.math.abs(top + bottom - size) > size * .12f) return null

        // Require broad, opaque corner samples as well as overall coverage so a
        // circular logo or a diamond is not stretched into an artificial tile.
        for (yf in listOf(.16f, .84f)) for (xf in listOf(.16f, .84f)) {
            if (!opaque(pixels[(top + ((height - 1) * yf).toInt()) * size +
                    left + ((width - 1) * xf).toInt()])) return null
        }
        val output = IntArray(width * height)
        for (y in 0 until height) {
            val offset = (top + y) * size + left
            val start = (0 until width).firstOrNull { opaque(pixels[offset + it]) } ?: return null
            val end = (width - 1 downTo 0).firstOrNull { opaque(pixels[offset + it]) } ?: return null
            for (x in 0 until width) {
                val pixel = pixels[offset + x]
                if (x in start..end && !opaque(pixel)) return null
                val edge = pixels[offset + x.coerceIn(start, end)] or 0xff000000.toInt()
                val color = if (x in start..end) pixel or 0xff000000.toInt() else edge
                output[y * width + x] = color
            }
        }
        return Tile(output, width, height)
    }
}
