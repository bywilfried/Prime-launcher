package app.lawnchair.icons

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.Intent.ACTION_DATE_CHANGED
import android.content.Intent.ACTION_PACKAGE_ADDED
import android.content.Intent.ACTION_PACKAGE_CHANGED
import android.content.Intent.ACTION_PACKAGE_REMOVED
import android.content.Intent.ACTION_TIMEZONE_CHANGED
import android.content.Intent.ACTION_TIME_CHANGED
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ComponentInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageItemInfo
import android.content.res.Resources
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.UserHandle
import android.os.UserManager
import android.util.ArrayMap
import android.util.Log
import androidx.core.content.getSystemService
import androidx.core.graphics.drawable.toDrawable
import app.lawnchair.data.iconoverride.IconOverrideRepository
import app.lawnchair.icons.iconpack.IconPack
import app.lawnchair.icons.iconpack.IconPackProvider
import app.lawnchair.icons.picker.IconEntry
import app.lawnchair.icons.picker.IconType
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.util.MultiSafeCloseable
import app.lawnchair.util.isPackageInstalled
import app.lawnchair.util.requireSystemService
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.dagger.ApplicationContext
import com.android.launcher3.dagger.LauncherAppSingleton
import com.android.launcher3.graphics.ThemeManager
import com.android.launcher3.icons.ClockDrawableWrapper
import com.android.launcher3.icons.LauncherIconProvider
import com.android.launcher3.icons.LauncherIcons
import com.android.launcher3.icons.mono.ThemedIconDrawable
import com.android.launcher3.util.ComponentKey
import com.android.launcher3.util.SafeCloseable
import javax.inject.Inject
import org.xmlpull.v1.XmlPullParser

@LauncherAppSingleton
class LawnchairIconProvider @Inject constructor(
    @ApplicationContext private val context: Context,
    val themeManager: ThemeManager,
) : LauncherIconProvider(
    context,
    themeManager,
) {
    private val prefs = PreferenceManager.getInstance(context)
    private val themedIconsEnabled get() = prefs.themedIcons.get()
    private val anyThemedSurface get() = themedIconsEnabled || prefs.drawerThemedIcons.get()

    private val iconPackPref = prefs.iconPackPackage
    private val themedIconSourcePref = prefs.themedIconPackPackage

    private val iconPackProvider = IconPackProvider.INSTANCE.get(context)
    private val overrideRepo = IconOverrideRepository.INSTANCE.get(context)
    private val nativeClockProvider = NativeClockIconProvider(context)

    private val iconPack
        get() = iconPackProvider.getIconPack(iconPackPref.get())?.apply { loadBlocking() }
    private val themedIconSource
        get() = iconPackProvider.getIconPack(themedIconSourcePref.get())?.apply { loadBlocking() }

    private val themeMapLock = Any()
    private var themeMapName: String = ""
    private var themeMapEnabled: Boolean? = null
    private var _themeMap: Map<String, ThemeData>? = null

    val themeMap: Map<String, ThemeData>
        get() = synchronized(themeMapLock) {
            val sourceName = themedIconSource?.packPackageName.orEmpty()
            val enabled = anyThemedSurface
            if (
                _themeMap == null ||
                themeMapName != sourceName ||
                themeMapEnabled != enabled
            ) {
                themeMapName = sourceName
                themeMapEnabled = enabled
                _themeMap = if (enabled) getThemedIconMap() else DISABLED_MAP
            }
            _themeMap!!
        }

    val systemIconState = themeManager.iconState

    private fun resolveIconEntry(componentName: ComponentName, user: UserHandle): IconEntry? {
        val componentKey = ComponentKey(componentName, user)
        // first look for user-overridden icon
        val overrideItem = overrideRepo.overridesMap[componentKey]
        if (overrideItem != null) {
            return overrideItem.toIconEntry()
        }

        val iconPack = iconPack ?: return null
        // then look for dynamic calendar
        val calendarEntry = iconPack.getCalendar(componentName)
        if (calendarEntry != null) {
            return calendarEntry
        }
        // finally, look for normal icon
        return iconPack.getIcon(componentName)
    }

    /**
     * Resolves the launch component for icon-pack lookup.
     *
     * Avoid [android.content.pm.PackageManager.getLaunchIntentForPackage], which only sees the
     * current user — work/private profile apps would otherwise fall back to the system icon.
     * Prefer the real component from [ComponentInfo], then [LauncherApps] for the app's user.
     */
    private fun resolveComponentName(
        info: PackageItemInfo,
        appInfo: ApplicationInfo,
        user: UserHandle,
    ): ComponentName? {
        if (info is ComponentInfo && !info.name.isNullOrEmpty()) {
            return ComponentName(info.packageName ?: appInfo.packageName, info.name)
        }
        return resolveLaunchComponent(appInfo.packageName, user)
    }

    private fun resolveLaunchComponent(packageName: String, user: UserHandle): ComponentName? {
        return try {
            val launcherApps: LauncherApps = context.requireSystemService()
            launcherApps.getActivityList(packageName, user).firstOrNull()?.componentName
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to resolve launch component for $packageName user=$user", t)
            null
        }
    }

    private fun getNativeIcon(
        info: PackageItemInfo,
        appInfo: ApplicationInfo,
        component: ComponentName?,
        dpi: Int,
    ): Drawable {
        val mode = prefs.dynamicClockMode.get()
        nativeClockProvider.load(component, info as? ActivityInfo, appInfo, dpi, mode)?.let { return it }
        // The configured system clock is supported by upstream package-level metadata.
        // Respect Prime's mode instead of allowing the superclass to animate it unconditionally.
        if (appInfo.packageName == mClock?.packageName) {
            ClockDrawableWrapper.forPackage(context, appInfo.packageName, dpi, mode)?.let { return it }
            return loadPackageIconWithFallback(info, appInfo, dpi)
        }
        return super.getIcon(info, appInfo, dpi)
    }

    override fun getIcon(
        info: PackageItemInfo,
        appInfo: ApplicationInfo,
        iconDpi: Int,
    ): Drawable = getIconInternal(info, appInfo, iconDpi, null)

    /** Prime renders home/drawer shapes independently. A non-themed surface must get
     * the original icon even when another surface uses a monochrome version. */
    fun getIconForPrimeSurface(info: ActivityInfo, iconDpi: Int, useTheme: Boolean): Drawable =
        getIconInternal(info, info.applicationInfo, iconDpi, useTheme)

    private fun getIconInternal(
        info: PackageItemInfo,
        appInfo: ApplicationInfo,
        iconDpi: Int,
        surfaceTheme: Boolean?,
    ): Drawable {
        val packageName = appInfo.packageName
        val user = UserHandle.getUserHandleForUid(appInfo.uid)
        val componentName = resolveComponentName(info, appInfo, user)
        val iconEntry = componentName?.let { resolveIconEntry(it, user) }
        val iconPackEntry = if (iconEntry?.type == IconType.Calendar) {
            iconEntry.resolveDynamicCalendar(getDay())
        } else iconEntry
        val iconPackIcon = iconPackEntry?.let { iconPackProvider.getDrawable(it, iconDpi, user) }
        val base = iconPackIcon ?: getNativeIcon(info, appInfo, componentName, iconDpi)
        // Explicit surface requests must not depend on the workspace switch.
        // The shared cache keeps its original workspace policy.
        if (surfaceTheme == false || (surfaceTheme == null && !themedIconsEnabled)) return base

        // Obtain the system icon only when we need its monochrome or dynamic layer.
        val systemIcon = if (iconPackIcon != null) getNativeIcon(info, appInfo, componentName, iconDpi) else base
        // Preserve the clock's extender/animation on Android versions supporting it.
        if (base is ClockDrawableWrapper && (surfaceTheme == null || base.monochrome != null)) return base

        val isCalendar = packageName == mCalendar?.packageName || iconEntry?.type == IconType.Calendar
        val isClock = base is ClockDrawableWrapper || systemIcon is ClockDrawableWrapper ||
            packageName == mClock?.packageName ||
            iconEntry?.let { iconPackProvider.getClockMetadata(it) } != null
        val nativeMono = runCatching {
            when {
                isCalendar || isClock -> monochromeLayer(systemIcon)
                    ?: (info as? ActivityInfo)?.let { ThemedIconCompat.getThemedIcon(context, it) }
                info is ActivityInfo -> ThemedIconCompat.getThemedIcon(context, info)
                componentName != null -> ThemedIconCompat.getThemedIcon(context, componentName)
                else -> monochromeLayer(systemIcon)
            }
        }.getOrNull()
        val packMono = runCatching {
            val themeData = getThemeDataForPackage(packageName)
            if (isCalendar && themeData is PrimeThemeData) themeData.loadForDay(getDay())
            else themeData?.loadPaddedDrawable()
        }.getOrNull()
        val mono = (if (prefs.prioritizeThemedIconPack.get()) packMono ?: nativeMono
            else nativeMono ?: packMono)
            ?: (if (isClock) runCatching {
                ThemeData(context.resources, R.drawable.themed_icon_static_clock).loadPaddedDrawable()
            }.getOrNull() else null)
            ?: return base

        if (surfaceTheme == true) {
            // Explicitly render the theme on the selected surface, including Android 11.
            return renderMonochrome(mono)
        }
        if (Utilities.ATLEAST_T && base is AdaptiveIconDrawable && iconPackIcon == null) {
            // Preserve the original background/foreground in the shared icon cache.
            // Existing BaseIconFactory can produce its themed bitmap separately.
            return CustomAdaptiveIconDrawable(base.background, base.foreground, mono)
        }
        // On older Android, the existing bitmap cache has no independent monochrome
        // layer. Only use the precolored icon globally when both surfaces are themed.
        if (prefs.drawerThemedIcons.get()) return renderMonochrome(mono)
        return base
    }

    private fun renderMonochrome(mono: Drawable): Drawable {
        val colors = ThemedIconDrawable.getColors(context)
        val foreground = mono.constantState?.newDrawable()?.mutate() ?: mono.mutate()
        foreground.setTint(colors[1])
        return CustomAdaptiveIconDrawable(colors[0].toDrawable(), foreground)
    }

    private fun monochromeLayer(drawable: Drawable): Drawable? =
        (drawable as? CustomAdaptiveIconDrawable)?.monochrome
            ?: if (Utilities.ATLEAST_T && drawable is AdaptiveIconDrawable) drawable.monochrome else null

    /** Calendar packs may provide one monochrome resource per day instead of a static drawable. */
    private class PrimeThemeData(private val resources: Resources, private val resId: Int) :
        ThemeData(resources, resId) {
        fun loadForDay(day: Int): Drawable? {
            if (resources.getResourceTypeName(resId) != "array") return loadPaddedDrawable()
            val array = resources.obtainTypedArray(resId)
            val dayRes = try {
                array.getResourceId(day, 0)
            } finally {
                array.recycle()
            }
            return if (dayRes != 0) ThemeData(resources, dayRes).loadPaddedDrawable() else null
        }
    }

    override fun getStateForApp(info: ApplicationInfo?): String {
        val base = super.getStateForApp(info)
        val overrideState = if (info != null) {
            val user = UserHandle.getUserHandleForUid(info.uid)
            overrideRepo.getPackageOverrideState(info.packageName, user)
        } else {
            ""
        }
        return "$base|lc:" +
            "ip=${iconPackPref.get()}," +
            "tip=${themedIconSourcePref.get()}," +
            "ti=${prefs.themedIcons.get()}," +
            "dti=${prefs.drawerThemedIcons.get()}," +
            "native-clock-v1=${prefs.dynamicClockMode.get()}," +
            "fm=${prefs.forceIconMonochrome.get()}," +
            "mono-v2=${prefs.prioritizeThemedIconPack.get()}:" +
            (if (anyThemedSurface) runCatching { ThemedIconDrawable.getColors(context).joinToString(",") }.getOrDefault("") else "") + "," +
            "tb=${prefs.tintIconPackBackgrounds.get()}," +
            // Explicitly invalidate persisted app bitmaps even if the package
            // and icon shape did not change between launcher builds.
            "smart=${LauncherIcons.SMART_ICON_CACHE_VERSION}:${prefs.smartLegacyIcons.get()}:" +
            "${prefs.wrapAdaptiveIcons.get()}:${prefs.transparentIconBackground.get()}," +
            "ov=$overrideState"
    }

    override fun getThemeDataForPackage(packageName: String?): ThemeData? {
        return themeMap[packageName]
    }

    override fun getThemedIconMap(): MutableMap<String, ThemeData> {
        val themedIconMap = ArrayMap<String, ThemeData>()

        fun ArrayMap<String, ThemeData>.updateFromResources(
            resources: Resources,
            packageName: String,
        ) {
            try {
                @SuppressLint("DiscouragedApi")
                val xmlId = resources.getIdentifier("grayscale_icon_map", "xml", packageName)
                if (xmlId != 0) {
                    val parser = resources.getXml(xmlId)
                    val depth = parser.depth
                    var type: Int
                    while (
                        (
                            parser.next()
                                .also { type = it } != XmlPullParser.END_TAG || parser.depth > depth
                            ) &&
                        type != XmlPullParser.END_DOCUMENT
                    ) {
                        if (type != XmlPullParser.START_TAG) continue
                        if (TAG_ICON == parser.name) {
                            val pkg = parser.getAttributeValue(null, ATTR_PACKAGE)
                            val iconId = parser.getAttributeResourceValue(null, ATTR_DRAWABLE, 0)
                            if (iconId != 0 && pkg.isNotEmpty()) {
                                this[pkg] = PrimeThemeData(resources, iconId)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Unable to parse icon map.", e)
            }
        }

        // first, get Lawnchair's internal grayscale icon map
        themedIconMap.updateFromResources(
            resources = context.resources,
            packageName = context.packageName,
        )

        if (context.packageManager.isPackageInstalled(packageName = themeMapName)) {
            // get the grayscale icon map of the supported icon pack
            themedIconMap.updateFromResources(
                resources = context.packageManager.getResourcesForApplication(themeMapName),
                packageName = themeMapName,
            )
        }

        return themedIconMap
    }

    override fun registerIconChangeListener(
        callback: IconChangeListener,
        handler: Handler,
    ): SafeCloseable {
        return MultiSafeCloseable().apply {
            add(super.registerIconChangeListener(callback, handler))
            add(IconPackChangeReceiver(context, handler, callback))
            add(LawniconsChangeReceiver(context, handler))
        }
    }

    private inner class IconPackChangeReceiver(
        private val context: Context,
        private val handler: Handler,
        private val callback: IconChangeListener,
    ) : SafeCloseable {

        private var calendarAndClockChangeReceiver: CalendarAndClockChangeReceiver? = null
            set(value) {
                field?.close()
                field = value
            }
        private var iconState = themeManager.iconState
        private val iconPackPref = PreferenceManager.getInstance(context).iconPackPackage
        private val themedIconPackPref = PreferenceManager.getInstance(context).themedIconPackPackage

        private val subscription = iconPackPref.subscribeChanges {
            updateIconStateIfNeeded()
            recreateCalendarAndClockChangeReceiver()
        }
        private val themedIconSubscription = themedIconPackPref.subscribeChanges {
            updateIconStateIfNeeded()
        }

        private fun updateIconStateIfNeeded() {
            val newState = themeManager.iconState
            if (iconState != newState) {
                iconState = newState
                updateSystemState()
            }
        }

        init {
            recreateCalendarAndClockChangeReceiver()
        }

        private fun recreateCalendarAndClockChangeReceiver() {
            val iconPack = IconPackProvider.INSTANCE.get(context).getIconPack(iconPackPref.get())
            calendarAndClockChangeReceiver = if (iconPack != null) {
                CalendarAndClockChangeReceiver(context, handler, iconPack, callback)
            } else {
                null
            }
        }

        override fun close() {
            calendarAndClockChangeReceiver = null
            subscription.close()
            themedIconSubscription.close()
        }
    }

    private class CalendarAndClockChangeReceiver(
        private val context: Context,
        handler: Handler,
        private val iconPack: IconPack,
        private val callback: IconChangeListener,
    ) : BroadcastReceiver(),
        SafeCloseable {

        init {
            val filter = IntentFilter(ACTION_TIMEZONE_CHANGED)
            filter.addAction(ACTION_TIME_CHANGED)
            filter.addAction(ACTION_DATE_CHANGED)
            context.registerReceiver(this, filter, null, handler)
        }

        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                // Clock drawables read the current local time themselves. Only calendars
                // need an icon-cache refresh when the date or time zone changes.
                ACTION_TIMEZONE_CHANGED, ACTION_TIME_CHANGED, ACTION_DATE_CHANGED -> {
                    context.getSystemService<UserManager>()?.userProfiles?.forEach { user ->
                        iconPack.getCalendars().forEach { componentName ->
                            callback.onAppIconChanged(componentName.packageName, user)
                        }
                    }
                }
            }
        }

        override fun close() {
            context.unregisterReceiver(this)
        }
    }

    private inner class LawniconsChangeReceiver(
        private val context: Context,
        handler: Handler,
    ) : BroadcastReceiver(),
        SafeCloseable {

        init {
            val filter = IntentFilter(ACTION_PACKAGE_ADDED)
            filter.addAction(ACTION_PACKAGE_CHANGED)
            filter.addAction(ACTION_PACKAGE_REMOVED)
            filter.addDataScheme("package")
            context.registerReceiver(this, filter, null, handler)
        }

        override fun onReceive(context: Context, intent: Intent) {
            if (intent.data?.schemeSpecificPart != themedIconSourcePref.get()) return
            synchronized(themeMapLock) {
                _themeMap = null
            }
            updateSystemState()
        }

        override fun close() {
            context.unregisterReceiver(this)
        }
    }

    companion object {
        const val TAG = "LawnchairIconProvider"
    }
}
