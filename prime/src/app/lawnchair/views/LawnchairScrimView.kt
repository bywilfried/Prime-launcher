package app.lawnchair.views

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import androidx.core.graphics.ColorUtils
import app.lawnchair.blur.GlassSurface
import app.lawnchair.theme.blur.BlurTokens
import app.lawnchair.theme.blur.GlassDrawable
import com.android.launcher3.views.ActivityContext
import com.android.launcher3.views.ScrimColors
import android.util.AttributeSet
import app.lawnchair.preferences.PreferenceManager
import com.android.launcher3.R
import com.android.launcher3.util.SystemUiController
import com.android.launcher3.util.Themes
import com.android.launcher3.views.ScrimView

class LawnchairScrimView(context: Context, attrs: AttributeSet?) : ScrimView(context, attrs) {

    private var drawerOpacity = 0f
    private var drawerGlass: GlassDrawable? = null

    override fun setDrawingController(drawingController: ScrimView.ScrimDrawingController?) {
        super.setDrawingController(drawingController)
        val fullscreen = drawingController != null &&
            BlurTokens.isGlass(context, GlassSurface.DRAWER) &&
            !ActivityContext.lookupContext<com.android.launcher3.BaseActivity>(context).deviceProfile.shouldShowAllAppsOnSheet()
        if (fullscreen && drawerGlass == null) {
            val glass = BlurTokens.wrap(context, GlassSurface.DRAWER, GradientDrawable(), false, true) as? GlassDrawable
            if (glass != null) {
                glass.setColor(mBackgroundColor)
                drawerGlass = glass
                background = glass
                updateScrimBackgroundColor(mBackgroundColor)
            }
        } else if (!fullscreen) clearPrimeDrawerGlass()
    }

    fun clearPrimeDrawerGlass() {
        if (drawerGlass == null) return
        drawerGlass?.release()
        drawerGlass = null
        background = ColorDrawable(mBackgroundColor)
        super.setBackgroundColor(mBackgroundColor)
    }

    override fun setBackgroundColor(color: Int) {
        val glass = drawerGlass
        if (glass != null) {
            glass.setColor(color)
            updateScrimBackgroundColor(color)
        } else super.setBackgroundColor(color)
    }

    override fun isFullyOpaque(): Boolean = (drawerGlass == null || !BlurTokens.hasActiveBlur(context)) && super.isFullyOpaque()

    override fun getScrimColors(): ScrimColors = if (drawerGlass == null) {
        super.getScrimColors()
    } else ScrimColors(mBackgroundColor, (foreground as? ColorDrawable)?.color ?: Color.TRANSPARENT)

    init {
        val pm = PreferenceManager.getInstance(context)
        pm.drawerOpacity.subscribeValues(this) {
            drawerOpacity = it
        }
    }

    override fun updateSysUiColors() {
        val threshold = STATUS_BAR_COLOR_FORCE_UPDATE_THRESHOLD
        val forceChange = visibility == VISIBLE &&
            alpha > threshold &&
            Color.alpha(mBackgroundColor) / (255f * drawerOpacity) > threshold
        with(systemUiController) {
            if (forceChange) {
                updateUiState(SystemUiController.UI_STATE_SCRIM_VIEW, !isScrimDark)
            } else {
                updateUiState(SystemUiController.UI_STATE_SCRIM_VIEW, 0)
            }
        }
    }

    override fun isScrimDark() = if (drawerOpacity <= 0.3f) {
        !Themes.getAttrBoolean(context, R.attr.isWorkspaceDarkText)
    } else {
        if (drawerGlass != null) ColorUtils.calculateLuminance(mBackgroundColor) < 0.5
        else super.isScrimDark()
    }
}
