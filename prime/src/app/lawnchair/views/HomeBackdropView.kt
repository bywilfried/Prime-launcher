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

package app.lawnchair.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import app.lawnchair.blur.GlassSurface
import app.lawnchair.blur.glassConfigFor
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.theme.blur.BlurTokens
import app.lawnchair.theme.blur.GlassDrawable
import android.os.Build
import android.util.AttributeSet
import android.view.View
import app.lawnchair.blur.GlassPowerSave
import app.lawnchair.theme.blur.HomeBackdrop

/**
 * Draws the launcher's blurred wallpaper copy behind the workspace. It replaces the compositor
 * blur, which is much slower while the launcher animates or scrolls:
 * - with the home wallpaper surface, it is always shown on the home screen;
 * - with the drawer surface, it fades in with the depth blur (drawer, folders, widget picker).
 *
 * It hides while recents may show an app behind the launcher.
 */
class HomeBackdropView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private var shown = true
    private val wallpaperConfig by lazy {
        PreferenceManager.getInstance(context).glassConfigFor(GlassSurface.WALLPAPER)
    }
    private val nativeWallpaper by lazy {
        if (Build.VERSION.SDK_INT < 31) null else wallpaperConfig?.let { config ->
            runCatching {
                GlassDrawable(config.copy(liquidGlass = false), resources.displayMetrics.density).apply {
                    setWallpaperOnly(true)
                    setColor(Color.TRANSPARENT)
                    callback = this@HomeBackdropView
                }
            }.getOrNull()
        }
    }
    private val wallpaperTexture by lazy { BlurTokens.homeWallpaperTexture(context) }
    private var fade = 1f
    private var depth = 0f
    private var fadeAnimator: ValueAnimator? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
        updateAlpha()
    }

    /** Shows or hides the backdrop, fading in when [animate] is true. */
    fun setShown(show: Boolean, animate: Boolean) {
        if (shown == show) return
        shown = show
        if (!show) nativeWallpaper?.release()
        HomeBackdrop.current()?.isShown = show
        fadeAnimator?.cancel()
        fadeAnimator = null
        val target = if (show) 1f else 0f
        if (animate && show) {
            fadeAnimator = ValueAnimator.ofFloat(fade, target).apply {
                duration = FADE_MS
                addUpdateListener {
                    fade = it.animatedValue as Float
                    updateAlpha()
                }
                start()
            }
        } else {
            fade = target
            updateAlpha()
        }
    }

    /** The depth blur progress, 0 to 1, used when the backdrop only replaces the depth blur. */
    fun setDepth(progress: Float) {
        val value = progress.coerceIn(0f, 1f)
        if (value == depth) return
        depth = value
        updateAlpha()
    }

    /** Redraws after the backdrop loads or changes. */
    fun refresh() {
        updateAlpha()
        invalidate()
    }

    private fun updateAlpha() {
        val backdrop = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) HomeBackdrop.current() else null
        val level = when {
            backdrop == null -> 0f
            backdrop.coversWallpaper -> 1f
            backdrop.coversDepth -> depth
            else -> 0f
        }
        alpha = fade * level
    }

    override fun onDraw(canvas: Canvas) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val backdrop = HomeBackdrop.current() ?: return
        if (!backdrop.coversWallpaper && !backdrop.coversDepth) return
        // Battery saver turns blur off; the wallpaper then shows unblurred, as before. Without
        // compositor blur (API 29 and 30, unsupported or disabled) this copy is the blur itself.
        if (GlassPowerSave.isOn(context) || !shown) {
            nativeWallpaper?.release()
            return
        }
        if (backdrop.drawFull(canvas, this)) {
            nativeWallpaper?.release()
            wallpaperTexture?.let { it.setBounds(0, 0, width, height); it.draw(canvas) }
        } else if (Build.VERSION.SDK_INT >= 31) {
            nativeWallpaper?.let { it.setBounds(0, 0, width, height); it.draw(canvas) }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // Rotation and display changes don't recreate the launcher; the copy must follow.
        if (oldw != 0 && oldh != 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            HomeBackdrop.current()?.onWindowSizeChanged()
        }
    }

    override fun onDetachedFromWindow() {
        nativeWallpaper?.release()
        super.onDetachedFromWindow()
    }

    override fun hasOverlappingRendering() = false

    private companion object {
        const val FADE_MS = 150L
    }
}
