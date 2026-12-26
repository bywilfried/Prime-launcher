package app.lawnchair.animation

import android.animation.Animator
import android.animation.AnimatorSet
import android.content.Context
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import kotlin.math.roundToLong

/** Preserve relative timing between the folder, preview, icons, scrim and spring animations. */
object FolderAnimationTiming {
    @JvmStatic
    fun apply(context: Context, animator: AnimatorSet) {
        val prefs = PreferenceManager2.getInstance(context)
        val factor = when (prefs.folderAnimationSpeed.firstCached(prefs)) {
            "slow" -> 1.3
            "fast" -> 0.7
            else -> 1.0
        }
        if (factor != 1.0) scale(animator, factor)
    }

    private fun scale(animator: Animator, factor: Double) {
        animator.startDelay = (animator.startDelay * factor).roundToLong().coerceAtLeast(0L)
        if (animator is AnimatorSet) {
            animator.childAnimations.forEach { scale(it, factor) }
        } else if (animator.duration > 0) {
            animator.duration = (animator.duration * factor).roundToLong().coerceAtLeast(1L)
        }
    }
}
