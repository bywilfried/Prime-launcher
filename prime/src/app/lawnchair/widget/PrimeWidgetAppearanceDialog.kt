package app.lawnchair.widget

import android.app.AlertDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.lawnchair.ui.preferences.components.controls.SliderPreference
import app.lawnchair.ui.theme.LawnchairTheme
import app.lawnchair.util.ProvideLifecycleState
import com.android.launcher3.R
import com.android.launcher3.widget.LauncherAppWidgetHostView
import kotlin.math.roundToInt

/** Native modal window containing Prime's actual Material Expressive preference sliders. */
object PrimeWidgetAppearanceDialog {
    @JvmStatic
    fun showCorners(widget: LauncherAppWidgetHostView) {
        val original = widget.primeCornerRadiusDp
        var value = original
        var edited = false
        show(
            widget = widget,
            title = R.string.force_rounded_widgets,
            onApply = {
                if (edited) widget.setPrimeCornerRadiusDp(value)
                else widget.cancelPrimeCornerPreview()
            },
            onReset = { widget.resetPrimeCornerRadiusToGlobal() },
            onCancel = { widget.cancelPrimeCornerPreview() },
        ) {
            SliderPreference(
                label = stringResource(R.string.force_rounded_widgets),
                value = original.toFloat(),
                valueRange = 0f..32f,
                step = 2f,
                showUnit = "dp",
                onValueChangeFinished = {},
                onPreviewValueChange = {
                    value = it.roundToInt()
                    edited = true
                    widget.previewPrimeCornerRadiusDp(value)
                },
            )
        }
    }

    @JvmStatic
    fun showMargins(widget: LauncherAppWidgetHostView) {
        val original = widget.primeMarginsPercent
        val values = original.clone()
        val labels = intArrayOf(
            R.string.hotseat_bg_horizontal_inset_left,
            R.string.hotseat_bg_vertical_inset_top,
            R.string.hotseat_bg_horizontal_inset_right,
            R.string.hotseat_bg_vertical_inset_bottom,
        )
        show(
            widget = widget,
            title = R.string.widget_padding_label,
            onApply = {
                if (!values.contentEquals(original)) widget.setPrimeMarginsPercent(values)
                else widget.cancelPrimeMarginsPreview()
            },
            onReset = { widget.resetPrimeMarginsToGlobal() },
            onCancel = { widget.cancelPrimeMarginsPreview() },
        ) {
            labels.forEachIndexed { index, label ->
                SliderPreference(
                    label = stringResource(label),
                    value = original[index] / 100f,
                    valueRange = -1f..2f,
                    step = 0.05f,
                    showAsPercentage = true,
                    onValueChangeFinished = {},
                    onPreviewValueChange = {
                        values[index] = (it * 100).roundToInt()
                        widget.previewPrimeMarginsPercent(values)
                    },
                )
            }
        }
    }

    private fun show(
        widget: LauncherAppWidgetHostView,
        title: Int,
        onApply: () -> Unit,
        onReset: () -> Unit,
        onCancel: () -> Unit,
        content: @Composable () -> Unit,
    ) {
        if (widget.appWidgetId <= 0 || !widget.isAttachedToWindow) return
        // Launcher has its own lifecycle bridge. A separate dialog window does not inherit
        // those ViewTree owners automatically, so give the Compose host the same owners.
        val lifecycleOwner = widget.findViewTreeLifecycleOwner() ?: return
        val savedStateOwner = widget.findViewTreeSavedStateRegistryOwner() ?: return
        val view = ComposeView(widget.context).apply {
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(savedStateOwner)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                LawnchairTheme {
                    ProvideLifecycleState {
                        Column(
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) { content() }
                    }
                }
            }
        }
        var committed = false
        val dialog = AlertDialog.Builder(widget.context)
            .setTitle(title)
            .setView(view)
            .setPositiveButton(R.string.action_apply) { _, _ ->
                committed = true
                onApply()
            }
            .setNeutralButton(R.string.action_reset) { _, _ ->
                committed = true
                onReset()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.window?.decorView?.apply {
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(savedStateOwner)
        }
        dialog.setOnDismissListener {
            if (!committed) onCancel()
            view.disposeComposition()
        }
        dialog.show()
    }
}
