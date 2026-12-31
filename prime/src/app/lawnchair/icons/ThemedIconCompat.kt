package app.lawnchair.icons

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.graphics.drawable.Drawable
import android.util.Log
import android.util.Xml
import org.xmlpull.v1.XmlPullParser

/** Read app-supplied monochrome layers on Android versions before native themed icons. */
object ThemedIconCompat {
    const val TAG = "ThemedIconCompat"

    fun getThemedIcon(context: Context, componentName: ComponentName): Drawable? {
        val info = try {
            context.packageManager.getActivityInfo(componentName, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        return getThemedIcon(context, info)
    }

    @SuppressLint("UseCompatLoadingForDrawables")
    fun getThemedIcon(context: Context, activityInfo: ActivityInfo): Drawable? {
        val resources = try {
            context.packageManager.getResourcesForApplication(activityInfo.applicationInfo)
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        // An activity/alias can have an icon of its own. Try it before the package default.
        val iconIds = intArrayOf(activityInfo.icon, activityInfo.applicationInfo.icon)
        for (id in iconIds.distinct()) {
            if (id == 0) continue
            getThemedIcon(resources, id)?.let { return it }
        }
        return null
    }

    /** Also used by native clock metadata, whose adaptive resource differs from the static icon. */
    @SuppressLint("UseCompatLoadingForDrawables")
    fun getThemedIcon(resources: Resources, id: Int): Drawable? {
        try {
            resources.getXml(id).use { parser ->
                while (parser.eventType != XmlPullParser.START_TAG &&
                    parser.eventType != XmlPullParser.END_DOCUMENT
                ) parser.next()
                if (parser.name != "adaptive-icon") return@use
                val outerDepth = parser.depth
                while (parser.next() != XmlPullParser.END_DOCUMENT) {
                    if (parser.eventType == XmlPullParser.END_TAG && parser.depth <= outerDepth) break
                    if (parser.eventType == XmlPullParser.START_TAG &&
                        parser.depth == outerDepth + 1 && parser.name == "monochrome"
                    ) {
                        return parseMonochrome(resources, parser)
                    }
                }
            }
        } catch (_: Resources.NotFoundException) {
            // Bitmap and missing resources have no XML monochrome layer.
        } catch (e: Exception) {
            Log.d(TAG, "No usable monochrome layer: ${e.javaClass.simpleName}")
        }
        return null
    }

    private fun parseMonochrome(resources: Resources, parser: XmlResourceParser): Drawable? {
        val resourceId = parser.getAttributeResourceValue(
            "http://schemas.android.com/apk/res/android", "drawable", 0,
        )
        if (resourceId != 0) return resources.getDrawable(resourceId, null)
        val depth = parser.depth
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.END_TAG && parser.depth <= depth) return null
            if (parser.eventType == XmlPullParser.START_TAG && parser.depth == depth + 1) {
                return Drawable.createFromXmlInner(resources, parser, Xml.asAttributeSet(parser), null)
            }
        }
        return null
    }
}
