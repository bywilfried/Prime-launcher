/*
 * Copyright 2026, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.theme.blur

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RecordingCanvas
import android.graphics.RectF
import android.graphics.RenderNode
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.annotation.RequiresApi
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.blur.GlassSurface
import app.lawnchair.blur.glassConfigFor
import app.lawnchair.util.FileAccessManager
import app.lawnchair.util.FileAccessState
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.Executors.THREAD_POOL_EXECUTOR
import java.util.WeakHashMap
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A blurred copy of the static wallpaper that the launcher draws itself.
 *
 * This blurs the wallpaper once on a worker thread and keeps it in a [RenderNode] that follows the
 * wallpaper scroll offset. The dock and home folder icons draw slices of it.
 *
 * It needs permission to read the wallpaper and a static wallpaper. Otherwise [isReady] stays
 * false and those surfaces keep their existing Prime background.
 */
@SuppressLint("NewApi") // Instances only exist on API 29+, see the constructor.
class HomeBackdrop
@RequiresApi(Build.VERSION_CODES.Q)
private constructor(
    private val context: Context,
    /** Blur radius of the copy, in pixels. */
    private val blurRadiusPx: Float,
    val dockEnabled: Boolean,
    val folderPreviewEnabled: Boolean,
    val tintFraction: Float,
    val coversWallpaper: Boolean,
) {

    var isShown = true
    val coversDepth = false
    var onChanged: Runnable? = null
    private val node = RenderNode("HomeBackdrop")
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var bitmap: Bitmap? = null
    private var panWidth = 0
    private var offset = lastWallpaperOffset
    private var zoom = lastWallpaperZoom

    // Window size the copy was rendered for; a different size needs a new copy.
    private var renderedWidth = 0
    private var renderedHeight = 0
    private var generation = 0
    private var destroyed = false

    /** Whether there is a blurred wallpaper to draw. */
    val isReady: Boolean get() = bitmap != null

    /**
     * Whether the first load hasn't finished yet. Surfaces draw their original background
     * until a new snapshot is ready; see [awaitLoad].
     */
    var isLoading = false
        private set
    private val waiting = java.util.Collections.newSetFromMap(WeakHashMap<View, Boolean>())

    /** Redraws [host] when the current load finishes. */
    fun awaitLoad(host: View) {
        waiting.add(host)
    }

    // Views that draw a slice, with the window-to-view matrix their slice was recorded with.
    private val hosts = WeakHashMap<View, Matrix>()
    private val tmpMatrix = Matrix()

    private var observedRoot: View? = null
    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        invalidateMovedHosts()
        true
    }

    private val colorsListener = WallpaperManager.OnColorsChangedListener { _, which ->
        // Colors change with the wallpaper; reload the copy.
        if (which and WallpaperManager.FLAG_SYSTEM != 0) load()
    }

    private fun start() {
        try {
            WallpaperManager.getInstance(context)
                .addOnColorsChangedListener(colorsListener, Handler(Looper.getMainLooper()))
        } catch (e: RuntimeException) {
            Log.w(TAG, "Wallpaper listener unavailable", e)
        }
        load()
    }

    /**
     * Loads again if wallpaper access was granted since the last try, and drops the copy if it
     * was revoked, so no wallpaper pixels are kept without access.
     */
    fun onResume() {
        val access = hasWallpaperAccess()
        when {
            (isReady || isLoading) && !access -> {
                generation++
                apply(null, 0, 0)
            }

            !isReady && !isLoading && access -> load()
        }
    }

    /** The launcher window changed size (rotation, display change): render a new copy. */
    fun onWindowSizeChanged() {
        val (width, height) = windowSize()
        if (width == renderedWidth && height == renderedHeight) return
        if (!isReady && !isLoading) return
        // The old crop would leave part of the window unblurred; surfaces wait for the new one.
        generation++
        apply(null, 0, 0)
        load()
    }

    private fun windowSize(): Pair<Int, Int> {
        val wm = context.getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            return bounds.width() to bounds.height()
        }
        // The launcher window covers the whole display, system bars included.
        val size = android.graphics.Point()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealSize(size)
        return size.x to size.y
    }

    private fun hasWallpaperAccess(): Boolean {
        val files = FileAccessManager.getInstance(context)
        files.refresh()
        return files.wallpaperAccessState.value == FileAccessState.Full
    }

    private fun load() {
        if (destroyed) return
        if (!hasWallpaperAccess()) {
            generation++
            apply(null, 0, 0)
            return
        }
        val (width, height) = windowSize()
        if (width <= 0 || height <= 0) {
            finishWaiting()
            return
        }
        val radiusPx = blurRadiusPx
        // Keep the original background until the first snapshot is available.
        if (!isReady) isLoading = true
        val gen = ++generation
        THREAD_POOL_EXECUTOR.execute {
            val result = try {
                render(context, width, height, radiusPx)
            } catch (t: Throwable) {
                Log.w(TAG, "Wallpaper backdrop unavailable", t)
                null
            }
            MAIN_EXECUTOR.execute {
                if (gen != generation || destroyed) {
                    result?.bitmap?.recycle()
                    return@execute
                }
                // Rendered for a size the window no longer has, or access was revoked meanwhile.
                if (windowSize() != (width to height)) {
                    result?.bitmap?.recycle()
                    load()
                } else if (result != null && !hasWallpaperAccess()) {
                    result.bitmap.recycle()
                    apply(null, 0, 0)
                } else {
                    apply(result, width, height)
                }
            }
        }
    }

    private class Rendered(val bitmap: Bitmap, val fullWidth: Int, val top: Int, val fullHeight: Int)

    /** Where the bitmap is drawn in the node, in window pixels. */
    private val destRect = RectF()

    /**
     * Records the node's drawing from the bitmap. The system drops the display lists of all
     * render nodes when the launcher goes to the background; views record theirs again when
     * they redraw, but this node isn't a view, so [drawSlice] records it again when needed.
     */
    private fun recordNode() {
        val bmp = bitmap ?: return
        val canvas = node.beginRecording()
        try {
            canvas.drawBitmap(bmp, null, destRect, paint)
        } finally {
            node.endRecording()
        }
    }

    private fun apply(result: Rendered?, width: Int, height: Int) {
        if (result == null) {
            bitmap = null
            renderedWidth = 0
            renderedHeight = 0
            node.discardDisplayList()
        } else {
            bitmap = result.bitmap
            renderedWidth = width
            renderedHeight = height
            panWidth = result.fullWidth - width
            destRect.set(0f, result.top.toFloat(), result.fullWidth.toFloat(), (result.top + result.fullHeight).toFloat())
            node.setPosition(0, 0, result.fullWidth, result.top + result.fullHeight)
            try {
                recordNode()
                updateTranslation()
            } catch (e: RuntimeException) {
                Log.w(TAG, "Wallpaper display list unavailable", e)
                bitmap = null
                node.discardDisplayList()
                renderedWidth = 0
                renderedHeight = 0
            }
        }
        isLoading = false
        (hosts.keys + waiting).toList().forEach { it.invalidate() }
        hosts.clear()
        waiting.clear()
        onChanged?.run()
    }

    /** No load will run: leave waiting surfaces with their usual Prime background. */
    private fun finishWaiting() {
        if (!isLoading && waiting.isEmpty()) return
        isLoading = false
        waiting.toList().forEach { it.invalidate() }
        waiting.clear()
    }

    /** The wallpaper offset, 0 to 1, as applied to the system wallpaper. */
    private fun setWallpaperOffset(offset: Float) {
        if (!offset.isFinite() || offset == this.offset) return
        this.offset = offset
        updateTranslation()
    }

    private fun updateTranslation() {
        // The node is referenced by the views that draw it, so moving it needs no redraw.
        val tx = -offset * panWidth
        node.translationX = tx
        // The system scales the wallpaper about the display center for the depth zoom
        // (WallpaperService): from its max scale at home down to 1 when fully zoomed out.
        val scale = maxWallpaperScale + (1f - maxWallpaperScale) * zoom.coerceIn(0f, 1f)
        node.pivotX = renderedWidth / 2f - tx
        node.pivotY = renderedHeight / 2f
        node.scaleX = scale
        node.scaleY = scale
    }

    /** The system wallpaper zoom, 0 (home) to 1 (fully zoomed out). */
    private fun setWallpaperZoom(zoom: Float) {
        if (zoom.isNaN() || zoom == this.zoom) return
        this.zoom = zoom
        updateTranslation()
    }

    @JvmOverloads
    fun drawSlice(canvas: Canvas, host: View, shape: Path?, alpha: Float = 1f,
                  originX: Float = 0f, originY: Float = 0f): Boolean {
        if (!isShown || !host.isAttachedToWindow || canvas !is RecordingCanvas) return false
        if (!isReady) {
            awaitLoad(host)
            return false
        }
        if (alpha <= 0f) return true
        val save = if (alpha < 1f) {
            val rect = RectF()
            if (shape != null) shape.computeBounds(rect, true)
            else rect.set(0f, 0f, host.width.toFloat(), host.height.toFloat())
            canvas.saveLayerAlpha(rect, (alpha * 255).roundToInt())
        } else canvas.save()
        return try {
            if (!node.hasDisplayList()) recordNode()
            val matrix = hosts.getOrPut(host) { Matrix() }
            matrix.reset()
            host.transformMatrixToLocal(matrix)
            observe(host.rootView)
            if (shape != null) canvas.clipPath(shape)
            canvas.translate(-originX, -originY)
            canvas.concat(matrix)
            canvas.drawRenderNode(node)
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Wallpaper slice not supported by this device", e)
            generation++
            apply(null, 0, 0)
            false
        } finally {
            canvas.restoreToCount(save)
        }
    }

    fun drawFull(canvas: Canvas, host: View): Boolean = drawSlice(canvas, host, null)

    fun onWindowBlurChanged() {
        (hosts.keys + waiting).toList().forEach { it.invalidate() }
        onChanged?.run()
    }

    private fun observe(root: View) {
        if (observedRoot === root) return
        observedRoot?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(preDraw)
        observedRoot = root
        root.viewTreeObserver.addOnPreDrawListener(preDraw)
    }

    /**
     * A slice is recorded with its view's position. Views that move without redrawing, such as
     * folder icons on a scrolling page, are redrawn so the slice follows them.
     */
    private fun invalidateMovedHosts() {
        if (hosts.isEmpty()) return
        val entries = hosts.entries.iterator()
        while (entries.hasNext()) {
            val (view, recorded) = entries.next()
            if (!view.isAttachedToWindow) {
                entries.remove()
                continue
            }
            tmpMatrix.reset()
            view.transformMatrixToLocal(tmpMatrix)
            if (tmpMatrix != recorded) view.invalidate()
        }
    }

    private fun destroy() {
        destroyed = true
        generation++
        try {
            WallpaperManager.getInstance(context).removeOnColorsChangedListener(colorsListener)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Wallpaper listener removal failed", e)
        }
        observedRoot?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(preDraw)
        observedRoot = null
        hosts.clear()
        waiting.clear()
        node.discardDisplayList()
        bitmap = null
    }

    companion object {
        private const val TAG = "HomeBackdrop"

        /** One independent, in-memory wallpaper snapshot for the settings activity. */
        internal fun renderSettingsWallpaper(context: Context, width: Int, height: Int, radiusPx: Float): Bitmap? =
            render(context, width, height, radiusPx)?.bitmap

        private fun render(context: Context, width: Int, height: Int, radiusPx: Float): Rendered? {
            val wm = WallpaperManager.getInstance(context)
            // A live wallpaper animates; only the compositor can blur it.
            if (wm.wallpaperInfo != null) return null
            val original = wm.drawable ?: return null
            // WallpaperManager may share its drawable/bitmap. Never mutate its bounds or pixels.
            val drawable = original.constantState?.newDrawable()?.mutate() ?: original
            val dw = drawable.intrinsicWidth
            val dh = drawable.intrinsicHeight
            if (dw <= 0 || dh <= 0) return null

            // Cover the screen like the system wallpaper does: extra width pans with the offset.
            val scale = max(width / dw.toFloat(), height / dh.toFloat())
            val fullWidth = max(width, (dw * scale).roundToInt())
            val fullHeight = max(height, (dh * scale).roundToInt())
            val top = (height - fullHeight) / 2

            // A strong blur has no fine detail, so it is blurred, kept and drawn at a reduced size.
            // Cap working memory even for very wide panoramas or large displays.
            val memoryFactor = ceil(sqrt(fullWidth.toDouble() * fullHeight / 800_000.0)).toInt()
            val factor = max(memoryFactor, (radiusPx / 3f).toInt().coerceIn(1, 8))
            val small = Bitmap.createBitmap(
                ceil(fullWidth / factor.toFloat()).toInt(),
                ceil(fullHeight / factor.toFloat()).toInt(),
                Bitmap.Config.ARGB_8888,
            )
            val source = (drawable as? BitmapDrawable)?.bitmap
            val copy = if (source?.config == Bitmap.Config.HARDWARE) {
                source.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                null
            }
            try {
                Canvas(small).apply {
                    if (copy != null) {
                        drawBitmap(copy, null, RectF(0f, 0f, small.width.toFloat(), small.height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
                    } else {
                        val oldBounds = android.graphics.Rect(drawable.bounds)
                        try {
                            scale(1f / factor, 1f / factor)
                            drawable.setBounds(0, 0, fullWidth, fullHeight)
                            drawable.draw(this)
                        } finally {
                            drawable.bounds = oldBounds
                        }
                    }
                }
                // Only use opaque snapshots; a failed/empty wallpaper read is not a glass effect.
                if (android.graphics.Color.alpha(small.getPixel(small.width / 2, small.height / 2)) != 255) {
                    small.recycle()
                    return null
                }
                return Rendered(blur(small, radiusPx / factor), fullWidth, top, fullHeight)
            } finally {
                copy?.recycle()
            }
        }

        private fun blur(source: Bitmap, radius: Float): Bitmap {
            val width = source.width
            val height = source.height
            val pixels = IntArray(width * height)
            val scratch = IntArray(pixels.size)
            source.getPixels(pixels, 0, width, 0, 0, width, height)
            val boxRadius = (radius / 2f).roundToInt().coerceIn(1, 64)
            repeat(3) {
                PrimeBoxBlur.pass(pixels, scratch, width, height, boxRadius, true)
                PrimeBoxBlur.pass(scratch, pixels, width, height, boxRadius, false)
            }
            source.setPixels(pixels, 0, width, 0, 0, width, height)
            return source
        }


        @Volatile private var current: HomeBackdrop? = null

        @JvmStatic
        fun current(): HomeBackdrop? = current

        @JvmStatic
        fun start(launcher: Context): HomeBackdrop? {
            current?.destroy()
            current = null
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
            val prefs = PreferenceManager.getInstance(launcher)
            if (!prefs.primeGlassEnabled.get()) return null
            val dock = prefs.primeGlassDock.get()
            val folder = prefs.primeGlassFolderPreview.get()
            if (GlassSurface.entries.none { it != GlassSurface.SHEETS && it != GlassSurface.SETTINGS && prefs.glassConfigFor(it) != null }) return null
            val radius = prefs.primeGlassRadius.get().coerceIn(4, 48) * launcher.resources.displayMetrics.density
            return HomeBackdrop(
                launcher, radius, dock, folder,
                prefs.primeGlassTint.get().coerceIn(10, 90) / 100f,
                prefs.primeGlassWallpaper.get(),
            ).also {
                current = it
                it.start()
            }
        }

        @JvmStatic
        fun stop(backdrop: HomeBackdrop?) {
            if (backdrop == null || current !== backdrop) return
            backdrop.destroy()
            current = null
        }

        @JvmStatic
        fun notifyWindowBlurChanged() {
            current?.onWindowBlurChanged()
        }

        /** The last offset applied to the system wallpaper, for a backdrop that starts later. */
        @Volatile private var lastWallpaperOffset = 0.5f

        /** The last zoom applied to the system wallpaper, for a backdrop that starts later. */
        private var lastWallpaperZoom = 0f

        /**
         * The system wallpaper's scale at zoom 0 (config_wallpaperMaxScale, 1.1 on AOSP). 1 when
         * the platform doesn't say, which means no zoom.
         */
        private val maxWallpaperScale: Float by lazy {
            try {
                val res = android.content.res.Resources.getSystem()
                val id = res.getIdentifier("config_wallpaperMaxScale", "dimen", "android")
                if (id != 0) res.getFloat(id).takeIf { it >= 1f } ?: 1f else 1f
            } catch (t: Throwable) {
                1f
            }
        }

        /** The zoom the launcher just applied to the system wallpaper, 0 to 1. Main thread. */
        @JvmStatic
        fun onWallpaperZoom(zoom: Float) {
            if (zoom.isNaN()) return
            lastWallpaperZoom = zoom
            current?.setWallpaperZoom(zoom)
        }

        /**
         * The offset the launcher just applied to the system wallpaper, including its animation
         * when the page count changes. Main thread.
         */
        @JvmStatic
        fun onWallpaperOffset(offset: Float) {
            if (!offset.isFinite()) return
            lastWallpaperOffset = offset.coerceIn(0f, 1f)
            if (current != null) {
                MAIN_EXECUTOR.execute { current?.setWallpaperOffset(lastWallpaperOffset) }
            }
        }

    }
}
