package app.lawnchair.ui.preferences.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import com.android.launcher3.R

private enum class VisualStyle { CLASSIC, FROSTED, LIQUID }

@Composable
fun PrimeVisualStylePreference() {
    val prefs = preferenceManager()
    val enabled = prefs.primeGlassEnabled.getAdapter()
    val liquid = prefs.primeGlassLiquid.getAdapter()
    val style = when {
        !enabled.state.value -> VisualStyle.CLASSIC
        liquid.state.value -> VisualStyle.LIQUID
        else -> VisualStyle.FROSTED
    }
    ListPreference(
        label = stringResource(R.string.prime_visual_style),
        value = style,
        entries = listOf(
            ListPreferenceEntry(VisualStyle.CLASSIC) { stringResource(R.string.prime_visual_classic) },
            ListPreferenceEntry(VisualStyle.FROSTED) { stringResource(R.string.prime_visual_frosted) },
            ListPreferenceEntry(VisualStyle.LIQUID) { stringResource(R.string.prime_glass_liquid) },
        ),
        onValueChange = { selected ->
            if (selected == VisualStyle.CLASSIC) {
                // Turning glass off must not reset its appearance or selected surfaces.
                if (prefs.primeGlassEnabled.get()) enabled.onChange(false)
            } else {
                val useLiquid = selected == VisualStyle.LIQUID
                if (prefs.primeGlassLiquid.get() != useLiquid) liquid.onChange(useLiquid)
                if (!prefs.primeGlassEnabled.get()) enabled.onChange(true)
            }
        },
    )
}
