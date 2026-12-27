package app.lawnchair.icons.shape

import android.content.Context
import com.android.launcher3.R

/** Persist the selection mode independently of the shape it currently resolves to. */
object IconShapeSelection {
    const val DEFAULT = "prime_default"
    const val SAME_AS_APPS = "same_as_apps"

    fun defaultApp(context: Context): IconShape =
        IconShape.fromString(context.getString(R.string.config_default_icon_shape), context)
            ?: IconShape.Circle

    fun defaultFolder(context: Context): IconShape =
        IconShape.fromString(context.getString(R.string.config_default_folder_shape), context)
            ?: IconShape.Circle

    fun resolveApp(value: String, context: Context): IconShape =
        if (value == DEFAULT) defaultApp(context)
        else IconShape.fromString(value, context) ?: IconShapeManager.getSystemIconShape(context)

    fun resolveFolder(value: String, context: Context, appShape: IconShape): IconShape =
        when (value) {
            DEFAULT -> defaultFolder(context)
            SAME_AS_APPS -> appShape
            else -> IconShape.fromString(value, context) ?: IconShapeManager.getSystemIconShape(context)
        }

    fun resolveOverride(value: String?, context: Context, appShape: IconShape): IconShape? =
        when (value) {
            null -> null
            SAME_AS_APPS -> appShape
            else -> IconShape.fromString(value, context)
        }
}
