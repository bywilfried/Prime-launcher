package app.lawnchair.prime

import android.content.Context
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import com.android.launcher3.model.PrimePinnedDrawerShortcuts
import com.android.launcher3.model.data.AppInfo

object PrimeSelfAppVisibility {
    @JvmStatic
    fun shouldHide(context: Context, packageName: String?): Boolean =
        packageName == context.packageName &&
            PreferenceManager2.getInstance(context).hideSelfApp.firstCached()

    @JvmStatic
    fun shouldHide(context: Context, app: AppInfo): Boolean =
        shouldHide(context, app.componentName?.packageName) &&
            !PrimePinnedDrawerShortcuts.isDrawerEntry(context, app)
}
