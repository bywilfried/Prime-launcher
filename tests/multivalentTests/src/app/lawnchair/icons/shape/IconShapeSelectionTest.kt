package app.lawnchair.icons.shape

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.android.launcher3.R
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IconShapeSelectionTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun defaultModesResolveConfiguredPrimeShapes() {
        assertThat(IconShapeSelection.resolveApp(IconShapeSelection.DEFAULT, context))
            .isEqualTo(IconShape.fromString(context.getString(R.string.config_default_icon_shape), context))
        assertThat(IconShapeSelection.resolveFolder(IconShapeSelection.DEFAULT, context, IconShape.Heart))
            .isEqualTo(IconShape.fromString(context.getString(R.string.config_default_folder_shape), context))
    }

    @Test
    fun followAppsResolvesCurrentShapeInsteadOfSavingSnapshot() {
        assertThat(IconShapeSelection.resolveFolder(IconShapeSelection.SAME_AS_APPS, context, IconShape.Circle))
            .isEqualTo(IconShape.Circle)
        assertThat(IconShapeSelection.resolveFolder(IconShapeSelection.SAME_AS_APPS, context, IconShape.Diamond))
            .isEqualTo(IconShape.Diamond)
        assertThat(IconShapeSelection.resolveOverride(IconShapeSelection.SAME_AS_APPS, context, IconShape.Heart))
            .isEqualTo(IconShape.Heart)
        assertThat(IconShapeSelection.resolveOverride(null, context, IconShape.Heart)).isNull()
    }

    @Test
    fun existingPresetAndCustomValuesRemainValid() {
        val custom = IconShape.CustomCornerBased(IconShape.Sammy)
        assertThat(IconShapeSelection.resolveFolder("circle", context, IconShape.Diamond))
            .isEqualTo(IconShape.Circle)
        assertThat(IconShapeSelection.resolveFolder(custom.toString(), context, IconShape.Circle).toString())
            .isEqualTo(custom.toString())
    }
}
