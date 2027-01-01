/*
 * Copyright (C) 2016 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.launcher3.icons

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import com.android.launcher3.PrimeDebugLog
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.os.UserHandle
import com.android.launcher3.Flags
import com.android.launcher3.InvariantDeviceProfile
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.dagger.LauncherAppSingleton
import com.android.launcher3.dagger.LauncherComponentProvider.appComponent
import com.android.launcher3.graphics.ThemeManager
import com.android.launcher3.pm.UserCache
import com.android.launcher3.util.UserIconInfo
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import java.util.function.Consumer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import app.lawnchair.icons.ExtendedBitmapDrawable
import app.lawnchair.icons.shape.IconShape
import app.lawnchair.icons.shape.PathShapeDelegate
import app.lawnchair.preferences.PreferenceManager

/**
 * Wrapper class to provide access to [BaseIconFactory] and also to provide pool of this class that
 * are threadsafe.
 */
class LauncherIcons
@AssistedInject
internal constructor(
    @ApplicationContext context: Context,
    idp: InvariantDeviceProfile,
    private var themeManager: ThemeManager,
    private var userCache: UserCache,
    @Assisted private val pool: ConcurrentLinkedQueue<LauncherIcons>,
) : BaseIconFactory(context, idp.fillResIconDpi, idp.iconBitmapSize), AutoCloseable {

    private var primeIconShape: IconShape? = null
    private var preserveActionShortcutArtwork = false

    init {
        mThemeController = themeManager.themeController
    }

    /** Recycles a LauncherIcons that may be in-use. */
    fun recycle() {
        clear()
        pool.add(this)
    }

    override fun getUserInfo(user: UserHandle): UserIconInfo {
        return userCache.getUserInfo(user)
    }

    override fun getShapePath(drawable: AdaptiveIconDrawable, iconBounds: Rect): Path {
        primeIconShape?.let { shape ->
            return Path(shape.getMaskPath()).apply {
                val matrix = android.graphics.Matrix()
                matrix.setRectToRect(
                    RectF(0f, 0f, 100f, 100f),
                    RectF(iconBounds),
                    android.graphics.Matrix.ScaleToFit.FILL,
                )
                transform(matrix)
            }
        }
        if (!Flags.enableLauncherIconShapes()) return super.getShapePath(drawable, iconBounds)
        return themeManager.iconShape.getPath(iconBounds)
    }

    /**
     * Fill the mask for confidently detected legacy or embedded tiles. Preserve ordinary
     * adaptive artwork, dynamic/themed icons, icon packs and uncertain candidates.
     */
    protected override fun normalizeAndWrapToAdaptiveIcon(icon: Drawable?, outScale: FloatArray): Drawable? {
        val adapted = if (preserveActionShortcutArtwork) null else icon?.let { smartLegacyAdaptiveIcon(it) }
        return super.normalizeAndWrapToAdaptiveIcon(adapted ?: icon, outScale)
    }

    override fun wrapToAdaptiveIcon(icon: Drawable): AdaptiveIconDrawable =
        (if (preserveActionShortcutArtwork) null else smartLegacyAdaptiveIcon(icon)) ?: super.wrapToAdaptiveIcon(icon)

    /** Runs the exact detector for a selected source without touching the launcher cache. */
    fun inspectSmartIcon(icon: Drawable, shape: IconShape, user: UserHandle): String = withPrimeIconShape(shape) {
        buildString {
            val result = smartLegacyAdaptiveIcon(icon) { appendLine(it) }
            appendLine("decision=" + if (result != null) "adapted" else "standard")
            // Reproduce the per-surface render as well: a positive detector decision
            // with a white rendered edge points to a downstream normalization issue.
            runCatching {
                val prepared = preparePrimeIconForShape(icon, shape)
                val output = createPrimeIconBitmap(prepared, user, shape).icon
                val readable = if (output.config == Bitmap.Config.HARDWARE) {
                    output.copy(Bitmap.Config.ARGB_8888, false)
                } else output
                if (readable != null) {
                    try {
                        val x = (readable.width * .15f).toInt().coerceIn(0, readable.width - 1)
                        val y = (readable.height * .15f).toInt().coerceIn(0, readable.height - 1)
                        val edges = listOf(
                            readable.getPixel(x, readable.height / 2),
                            readable.getPixel(readable.width - 1 - x, readable.height / 2),
                            readable.getPixel(readable.width / 2, y),
                            readable.getPixel(readable.width / 2, readable.height - 1 - y),
                        ).joinToString(",") { it.toUInt().toString(16) }
                        appendLine("rendered=${readable.width}x${readable.height} edges=$edges")
                    } finally {
                        if (readable !== output) readable.recycle()
                    }
                }
            }.onFailure { appendLine("render error: ${it.javaClass.simpleName}: ${it.message}") }
        }
    }

    private fun smartLegacyAdaptiveIcon(icon: Drawable, trace: ((String) -> Unit)? = null): AdaptiveIconDrawable? {
        fun reject(reason: String): AdaptiveIconDrawable? {
            trace?.invoke("reject: " + reason)
            return null
        }
        trace?.invoke("drawable=${icon.javaClass.name} intrinsic=${icon.intrinsicWidth}x${icon.intrinsicHeight}")
        if (icon is AdaptiveIconDrawable) {
            trace?.invoke("background=${icon.background?.javaClass?.name} foreground=${icon.foreground?.javaClass?.name}")
        }
        if ((icon as? ExtendedBitmapDrawable)?.isFromIconPack == true) return reject("icon pack")
        // Dynamic/themed adaptive subclasses and user icon packs must remain untouched.
        val nativeAdaptive = icon is AdaptiveIconDrawable
        if (nativeAdaptive && (icon.javaClass != AdaptiveIconDrawable::class.java || mThemeController != null)) return reject("adaptive subclass/themed controller=" + (mThemeController != null))
        val prefs = PreferenceManager.getInstance(mContext)
        trace?.invoke("auto=${prefs.wrapAdaptiveIcons.get()} smart=${prefs.smartLegacyIcons.get()} transparent=${prefs.transparentIconBackground.get()}")
        if (!prefs.wrapAdaptiveIcons.get() || !prefs.smartLegacyIcons.get() || prefs.transparentIconBackground.get()) return reject("disabled by preferences")
        val shape = primeIconShape ?: (themeManager.iconShape as? PathShapeDelegate)?.iconShape
        // Prime's diamond-specific foreground clearance must stay independent of this conversion.
        if (shape?.key == "diamond") return reject("diamond")
        val width = icon.intrinsicWidth
        val height = icon.intrinsicHeight
        if (width <= 0 || height <= 0 || minOf(width, height) < maxOf(width, height) * .94f) return reject("intrinsic dimensions")

        return runCatching {
            val size = 256
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val oldBounds = Rect(icon.bounds)
            try {
                icon.setBounds(0, 0, size, size)
                icon.draw(Canvas(bitmap))
            } finally {
                icon.setBounds(oldBounds)
            }
            val pixels = IntArray(size * size)
            bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
            val observer = trace?.let { callback -> Consumer<String> { callback(it) } }
            val tile = PrimeLegacyIconAnalysis.detectNested(pixels, size, observer)
                ?: (if (nativeAdaptive) null else PrimeLegacyIconAnalysis.detect(pixels, size, observer))
                ?: return reject("no candidate")

            val cleaned = PrimeLegacyIconAnalysis.cleanNestedEdgeMatte(pixels, size, tile)
            if (tile.nested()) trace?.invoke("nested edge matte pixels=$cleaned")
            PrimeLegacyIconAnalysis.removeOuterMatte(pixels, size, tile)
            val offset = PrimeLegacyIconAnalysis.foregroundCenterOffset(pixels, size, tile)
            if (tile.nested()) trace?.invoke("foreground center offset=${offset[0]},${offset[1]}")
            if (tile.nested()) bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
            val cropped = if (tile.nested()) {
                // Isolate the source rectangle before filtering, so neighbouring
                // white matte pixels cannot bleed back into the resized tile.
                Bitmap.createBitmap(bitmap, tile.left(), tile.top(),
                    tile.right() - tile.left(), tile.bottom() - tile.top())
            } else bitmap
            val source = if (tile.nested()) Rect(0, 0, cropped.width, cropped.height)
                else Rect(tile.left(), tile.top(), tile.right(), tile.bottom())
            // First try full bleed. A slight inset can preserve a real logo close to
            // the mask edge while the detected background still fills the entire shape.
            // Do not extrapolate a discontinuous two-tone background at a new seam.
            val recenter = kotlin.math.abs(offset[0]) > .015f || kotlin.math.abs(offset[1]) > .015f
            val scales = when {
                tile.textured() -> floatArrayOf(.88f, .82f, .76f, .70f, .64f)
                tile.palette() != null -> floatArrayOf(1f)
                tile.nested() && recenter -> floatArrayOf(.94f, .88f, .82f, .76f, .70f, .64f)
                tile.nested() -> floatArrayOf(1f, .94f, .88f, .82f, .76f, .70f, .64f)
                else -> floatArrayOf(1f, .94f, .88f)
            }
            for (inset in scales) {
                val result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val scale = size.toFloat() / maxOf(source.width(), source.height()) * inset
                val destWidth = source.width() * scale
                val destHeight = source.height() * scale
                val dx = ((size - destWidth) / 2 + offset[0] * destWidth)
                    .coerceIn(0f, maxOf(0f, size - destWidth))
                val dy = ((size - destHeight) / 2 + offset[1] * destHeight)
                    .coerceIn(0f, maxOf(0f, size - destHeight))
                val dest = RectF(dx, dy, dx + destWidth, dy + destHeight)
                // Extend the estimated background into transparent or removed corners,
                // including smooth gradients, without changing the existing artwork.
                for (y in 0 until size) {
                    for (x in 0 until size) {
                        pixels[y * size + x] = tile.colorAt(
                            ((x - dest.left) / dest.width()).coerceIn(0f, 1f),
                            ((y - dest.top) / dest.height()).coerceIn(0f, 1f),
                        )
                    }
                }
                result.setPixels(pixels, 0, size, 0, 0, size, size)
                Canvas(result).drawBitmap(cropped, source, dest, Paint(Paint.FILTER_BITMAP_FLAG))
                val adaptive = createShapedAdaptiveIcon(result)
                adaptive.setBounds(0, 0, size, size)
                val mask = Region().apply {
                    setPath(getShapePath(adaptive, Rect(0, 0, size, size)), Region(0, 0, size, size))
                }
                // Every attempt must pass the same clipping protection.
                result.getPixels(pixels, 0, size, 0, 0, size, size)
                var clippedArtwork = 0
                pixelLoop@ for (y in 0 until size) {
                    for (x in 0 until size) {
                        // A textured square has no disposable foreground pixels.
                        // Require its whole rectangle (including filter margin) to fit.
                        val texturedArtwork = tile.textured() &&
                            x + 1 >= dest.left && x - 1 < dest.right &&
                            y + 1 >= dest.top && y - 1 < dest.bottom
                        if (!mask.contains(x, y) &&
                            (texturedArtwork || !tile.isBackground(
                                pixels[y * size + x],
                                ((x - dest.left) / dest.width()).coerceIn(0f, 1f),
                                ((y - dest.top) / dest.height()).coerceIn(0f, 1f),
                            ))
                        ) {
                            clippedArtwork++
                            if (trace == null) break@pixelLoop
                            if (clippedArtwork <= 8) trace.invoke("mask would clip artwork x=$x y=$y color=${pixels[y * size + x].toUInt().toString(16)}")
                        }
                    }
                }
                if (clippedArtwork == 0) {
                    trace?.invoke("mask accepted scale=$inset")
                    PrimeDebugLog.d("PrimeIconSizing", "smart tile nested=${tile.nested()} nativeAdaptive=$nativeAdaptive shape=${shape?.key} scale=$inset")
                    return@runCatching adaptive
                }
                trace?.invoke("mask rejected scale=$inset artwork pixels=$clippedArtwork")
            }
            reject("mask would clip artwork at all permitted scales")
        }.onFailure { trace?.invoke("exception=${it.javaClass.simpleName}: ${it.message}") }.getOrNull()
    }

    /** Runs icon creation with a view-local Prime mask without changing the global theme shape. */
    fun <T> withPrimeIconShape(shape: IconShape, block: LauncherIcons.() -> T): T {
        val previous = primeIconShape
        primeIconShape = shape
        return try {
            block()
        } finally {
            primeIconShape = previous
        }
    }

    /** Prepares an icon for a specific surface, without fitting it to the global mask first. */
    fun preparePrimeIconForShape(drawable: Drawable, shape: IconShape): Drawable =
        withPrimeIconShape(shape) {
            // Match the original per-view renderer when smart adaptation is disabled.
            // The common normalizer still honours the existing automatic-adaptive preference.
            if (drawable is AdaptiveIconDrawable) drawable else wrapToAdaptiveIcon(drawable)
        }

    /**
     * App-provided shortcut artwork is not a launcher glyph. Keep native adaptive
     * layers, or fill the mask once for a confidently identified bitmap tile.
     * This path is exclusive to Prime-generated app shortcuts.
     */
    fun createPrimeActionShortcutBitmap(drawable: Drawable, user: UserHandle, shape: IconShape?): BitmapInfo {
        val source = if (shape == null) {
            prepareActionShortcutDrawable(drawable)
        } else {
            withPrimeIconShape(shape) { prepareActionShortcutDrawable(drawable) }
        }
        // Do not run legacy detection a second time on the native or newly
        // fitted adaptive artwork during BaseIconFactory normalization.
        val previous = preserveActionShortcutArtwork
        preserveActionShortcutArtwork = true
        return try {
            if (shape == null) {
                createBadgedIconBitmap(source, BaseIconFactory.IconOptions().setUser(getUserInfo(user)))
            } else {
                createPrimeIconBitmap(source, user, shape)
            }
        } finally {
            preserveActionShortcutArtwork = previous
        }
    }

    private fun prepareActionShortcutDrawable(drawable: Drawable): Drawable {
        if (drawable is AdaptiveIconDrawable) return drawable
        return smartLegacyAdaptiveIcon(drawable)
            ?: runCatching { PrimeShortcutArtwork.fullBleedBitmap(drawable) }.getOrNull()?.let { createShapedAdaptiveIcon(it) }
            ?: super.wrapToAdaptiveIcon(drawable)
    }

    /** Rasterizes an adaptive icon with the Prime mask replacing the system/Lawnchair mask. */
    fun createPrimeIconBitmap(drawable: Drawable, user: UserHandle, shape: IconShape): BitmapInfo =
        withPrimeIconShape(shape) {
            val safeArea = foregroundSafeArea(shape)
            // Preserve the complete adaptive foreground artwork and its original
            // geometry. Cropping to measured alpha percentiles clipped circular
            // logos and changed the composition of ordinary app icons.
            // The Prime mask is applied independently by getShapePath().
            // ExtendedBitmapDrawable carries the icon-pack marker; its constant state
            // can otherwise unwrap it into a plain BitmapDrawable.
            val isolated = if (drawable is ClockDrawableWrapper ||
                (drawable is ExtendedBitmapDrawable && drawable.isFromIconPack)) {
                drawable
            } else {
                drawable.constantState?.newDrawable()?.mutate() ?: drawable
            }
            // Only the diamond needs extra foreground clearance. Inset the
            // *entire* foreground layer uniformly (80% width/height), never
            // crop its alpha bounds or scale the adaptive background.
            // Other shapes retain the original Android rendering unchanged.
            val source = if (shape.key == "diamond" && isolated is AdaptiveIconDrawable && isolated !is ClockDrawableWrapper &&
                isolated.foreground != null) {
                AdaptiveIconDrawable(
                    isolated.background,
                    InsetDrawable(isolated.foreground, 0.10f),
                )
            } else {
                isolated
            }
            PrimeDebugLog.d("PrimeIconSizing", "bitmap shape=${shape.key}, input=${drawable.javaClass.simpleName}, adaptive=${drawable is AdaptiveIconDrawable}, safeArea=${safeArea.width()}x${safeArea.height()}")
            createBadgedIconBitmap(
                source,
                BaseIconFactory.IconOptions().setUser(getUserInfo(user)),
            ).also { info ->
                // Check the actual bitmap returned by BaseIconFactory, rather than
                // assuming the foreground draw logs describe the final output.
                // A per-icon bitmap fingerprint lets us compare before/after
                // builds and identify a stale downstream cache.
                val output = info.icon
                val readable = if (output.config == Bitmap.Config.HARDWARE) {
                    output.copy(Bitmap.Config.ARGB_8888, false)
                } else output
                var fingerprint = 17
                var nonTransparent = 0
                if (readable != null) {
                    try {
                        val sampleStep = maxOf(1, readable.width / 16)
                        for (y in 0 until readable.height step sampleStep) {
                            for (x in 0 until readable.width step sampleStep) {
                                val pixel = readable.getPixel(x, y)
                                fingerprint = 31 * fingerprint + pixel
                                if ((pixel ushr 24) != 0) nonTransparent++
                            }
                        }
                    } finally {
                        if (readable !== output) readable.recycle()
                    }
                }
                PrimeDebugLog.d(
                    "PrimeIconSizing",
                    "output shape=${shape.key} size=${output.width}x${output.height} " +
                        "fingerprint=${fingerprint.toUInt().toString(16)} sampledOpaque=$nonTransparent",
                )
            }
        }

    /**
     * Adaptive foreground layers use oversized bounds (often 150% of the icon).
     * Rasterize once, measure visible alpha, and fit those pixels to the safe
     * area instead of scaling the oversized drawable bounds blindly.
     */
    private class FittedForegroundDrawable(
        private val delegate: Drawable,
        private val shape: IconShape,
        private val diagnosticFactor: Float? = null,
    ) : Drawable() {
        private var raster: Bitmap? = null
        private var contentBounds = Rect()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        override fun draw(canvas: Canvas) {
            val rect = bounds
            if (rect.isEmpty) return
            val bitmap = raster?.takeIf { it.width == rect.width() && it.height == rect.height() }
                ?: Bitmap.createBitmap(rect.width(), rect.height(), Bitmap.Config.ARGB_8888).also { bmp ->
                    val layerCanvas = Canvas(bmp)
                    delegate.bounds = Rect(0, 0, bmp.width, bmp.height)
                    delegate.draw(layerCanvas)
                    val pixels = IntArray(bmp.width * bmp.height)
                    bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                    // Trim sparse edge artifacts (shadows and stray pixels) before
                    // measuring the logo. A weighted centroid alone can move
                    // asymmetric logos away from the actual mask center.
                    val columns = DoubleArray(bmp.width)
                    val rows = DoubleArray(bmp.height)
                    var totalWeight = 0.0
                    for (y in 0 until bmp.height) for (x in 0 until bmp.width) {
                        val alpha = pixels[y * bmp.width + x] ushr 24
                        if (alpha > 32) {
                            val weight = alpha.toDouble()
                            columns[x] += weight
                            rows[y] += weight
                            totalWeight += weight
                        }
                    }
                    fun percentile(weights: DoubleArray, target: Double): Int {
                        var cumulative = 0.0
                        for (i in weights.indices) {
                            cumulative += weights[i]
                            if (cumulative >= target) return i
                        }
                        return weights.lastIndex
                    }
                    if (totalWeight > 0.0) {
                        // Discard the outer 1% of alpha mass on each axis.
                        val left = percentile(columns, totalWeight * 0.01)
                        val right = percentile(columns, totalWeight * 0.99) + 1
                        val top = percentile(rows, totalWeight * 0.01)
                        val bottom = percentile(rows, totalWeight * 0.99) + 1
                        contentBounds = Rect(left, top, right, bottom)
                    } else {
                        contentBounds = Rect(0, 0, bmp.width, bmp.height)
                    }
                    raster?.recycle()
                    raster = bmp
                }
            val contentWidth = contentBounds.width().toFloat()
            val contentHeight = contentBounds.height().toFloat()
            // The safe area is measured in the actual 100x100 shape mask.
            // Convert it to the 150%-sized adaptive foreground layer. Fit
            // according to the artwork's own aspect ratio, not a fixed square.
            val visibleIconSize = minOf(rect.width(), rect.height()) / 1.5f
            // Fit each artwork's own aspect ratio into the actual shape, not
            // the single maximum-area rectangle (which can be wrong for a
            // wide logo in a diamond, or a tall logo in a narrow mask).
            val mask = android.graphics.Region().apply {
                setPath(shape.getMaskPath(), android.graphics.Region(0, 0, 100, 100))
            }
            val aspect = contentWidth / contentHeight
            fun fits(halfHeight: Float): Boolean {
                val halfWidth = halfHeight * aspect
                if (halfWidth >= 50f || halfHeight >= 50f) return false
                // Sample all four edges: corners alone miss concave masks.
                for (i in 0..40) {
                    val t = i / 40f
                    val x = 50f - halfWidth + 2f * halfWidth * t
                    val y = 50f - halfHeight + 2f * halfHeight * t
                    if (!mask.contains(x.toInt(), (50f - halfHeight).toInt()) ||
                        !mask.contains(x.toInt(), (50f + halfHeight).toInt()) ||
                        !mask.contains((50f - halfWidth).toInt(), y.toInt()) ||
                        !mask.contains((50f + halfWidth).toInt(), y.toInt())) return false
                }
                return true
            }
            var low = 0f
            var high = minOf(49f, 49f / aspect)
            repeat(12) {
                val mid = (low + high) / 2f
                if (fits(mid)) low = mid else high = mid
            }
            // Ten percent clearance from the shape boundary keeps artwork
            // visually separated from sharp tips and antialiased edges.
            val safeHeight = 2f * low * 0.90f
            val safeWidth = safeHeight * aspect
            val maxWidth = visibleIconSize * safeWidth / 100f
            val maxHeight = visibleIconSize * safeHeight / 100f
            val fit = minOf(maxWidth / contentWidth, maxHeight / contentHeight)
            val factor = diagnosticFactor ?: minOf(1f, fit)
            // The robust foreground bounds are centered on the mask.
            // Avoid an additional centroid shift: asymmetric artwork such as
            // shields can otherwise look off-center even when bounds are correct.
            val cx = rect.exactCenterX()
            val cy = rect.exactCenterY()
            val dest = RectF(
                cx - contentWidth * factor / 2f,
                cy - contentHeight * factor / 2f,
                cx + contentWidth * factor / 2f,
                cy + contentHeight * factor / 2f,
            )
            canvas.drawBitmap(bitmap, contentBounds, dest, paint)
            PrimeDebugLog.d("PrimeIconSizing", "foreground fitted factor=$factor shape=${shape.key} safe=${safeWidth}x${safeHeight} max=${maxWidth}x${maxHeight} content=${contentWidth}x$contentHeight bounds=$contentBounds")
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Android")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    /**
     * Find the largest centered axis-aligned rectangle wholly inside the
     * selected mask. Unlike checking only four corners, sample each edge:
     * concave/star masks can cut into a rectangle between its corners.
     * Use a conservative inset to allow for antialiased mask boundaries.
     */
    private fun foregroundSafeArea(shape: IconShape): RectF {
        val region = android.graphics.Region().apply {
            setPath(shape.getMaskPath(), android.graphics.Region(0, 0, 100, 100))
        }
        fun fits(halfWidth: Float, halfHeight: Float): Boolean {
            for (i in 0..20) {
                val t = i / 20f
                val x = 50f - halfWidth + 2f * halfWidth * t
                val y = 50f - halfHeight + 2f * halfHeight * t
                if (!region.contains(x.toInt(), (50f - halfHeight).toInt()) ||
                    !region.contains(x.toInt(), (50f + halfHeight).toInt()) ||
                    !region.contains((50f - halfWidth).toInt(), y.toInt()) ||
                    !region.contains((50f + halfWidth).toInt(), y.toInt())) return false
            }
            return true
        }
        // Maximize usable area across possible rectangle aspect ratios.
        var bestWidth = 0f
        var bestHeight = 0f
        var bestArea = 0f
        for (ratioStep in 1..40) {
            val ratio = ratioStep / 20f
            var low = 0f
            var high = minOf(49f, 49f / ratio)
            repeat(10) {
                val mid = (low + high) / 2f
                if (fits(mid * ratio, mid)) low = mid else high = mid
            }
            val width = low * ratio
            val height = low
            val area = width * height
            if (area > bestArea) {
                bestArea = area
                bestWidth = width
                bestHeight = height
            }
        }
        return RectF(50f - bestWidth, 50f - bestHeight,
            50f + bestWidth, 50f + bestHeight)
    }

    override fun close() {
        recycle()
    }

    @AssistedFactory
    internal interface LauncherIconsFactory {
        fun create(pool: ConcurrentLinkedQueue<LauncherIcons>): LauncherIcons
    }

    @LauncherAppSingleton
    class IconPool @Inject internal constructor(private val factory: LauncherIconsFactory) {
        private var pool = ConcurrentLinkedQueue<LauncherIcons>()

        fun obtain(): LauncherIcons = pool.let { it.poll() ?: factory.create(it) }

        fun clear() {
            pool = ConcurrentLinkedQueue()
        }
    }

    companion object {
        const val SMART_ICON_CACHE_VERSION = 6
        private val comparisonCount = AtomicInteger(0)

        private fun bitmapFingerprint(output: Bitmap): String {
            val step = maxOf(1, output.width / 16)
            var fingerprint = 17
            for (y in 0 until output.height step step) {
                for (x in 0 until output.width step step) {
                    fingerprint = 31 * fingerprint + output.getPixel(x, y)
                }
            }
            return fingerprint.toUInt().toString(16)
        }


        /**
         * Return a new LauncherIcons instance from the global pool. Allows us to avoid allocating
         * new objects in many cases.
         */
        @JvmStatic
        fun obtain(context: Context): LauncherIcons = context.appComponent.iconPool.obtain()

        @JvmStatic fun clearPool(context: Context) = context.appComponent.iconPool.clear()
    }
}
