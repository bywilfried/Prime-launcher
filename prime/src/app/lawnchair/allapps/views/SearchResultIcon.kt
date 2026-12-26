package app.lawnchair.allapps.views

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.os.UserHandle
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.launcher
import app.lawnchair.search.adapter.SearchTargetCompat
import app.lawnchair.util.runOnMainThread
import com.android.launcher3.BubbleTextView
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings
import com.android.launcher3.R
import com.android.launcher3.icons.BaseIconFactory
import com.android.launcher3.icons.BitmapInfo
import com.android.launcher3.icons.IconProvider
import com.android.launcher3.icons.LauncherIcons
import com.android.launcher3.icons.cache.CacheLookupFlag.Companion.DEFAULT_LOOKUP_FLAG
import com.android.launcher3.model.data.ItemInfoWithIcon
import com.android.launcher3.model.data.PackageItemInfo
import com.android.launcher3.model.data.SearchActionItemInfo
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.android.launcher3.touch.ItemClickHandler
import com.android.launcher3.touch.ItemLongClickListener
import com.android.launcher3.util.ComponentKey
import com.android.launcher3.util.Executors
import com.android.systemui.util.dpToPx

class SearchResultIcon(context: Context, attrs: AttributeSet?) :
    BubbleTextView(context, attrs),
    SearchResultView,
    View.OnClickListener,
    View.OnLongClickListener {

    private val launcher = context.launcher
    private var boundId = ""
    private var flags = 0
    private var allowLongClick = false
    private var callback: ((info: ItemInfoWithIcon) -> Unit)? = null

    private val searchResultMargin = resources.getDimensionPixelSize(R.dimen.search_result_margin)
    private var primeSearchLabelLayout = false
    private var defaultPaddingLeft = -1
    private var defaultPaddingRight = -1

    override fun onFinishInflate() {
        super.onFinishInflate()
        setLongPressTimeoutFactor(1f)
        onFocusChangeListener = launcher.focusHandler
        setOnClickListener(this)
        setOnLongClickListener(this)
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            launcher.deviceProfile.allAppsProfile.cellHeightPx,
        )
        defaultPaddingLeft = paddingLeft
        defaultPaddingRight = paddingRight
    }

    /** Only Prime Search's overlay uses full cell width for wrapping app names. */
    fun setPrimeSearchLabelLayout(enabled: Boolean) {
        primeSearchLabelLayout = enabled
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        if (defaultPaddingLeft == -1) {
            defaultPaddingLeft = paddingLeft
            defaultPaddingRight = paddingRight
        }
        val isLayoutHorizontal = compoundDrawablesRelative[0] != null || compoundDrawablesRelative[2] != null
        if (isLayoutHorizontal) {
            if (paddingLeft != defaultPaddingLeft || paddingRight != defaultPaddingRight) {
                setPadding(defaultPaddingLeft, paddingTop, defaultPaddingRight, paddingBottom)
            }
        } else if (width > 0) {
            val desiredWidth = if (primeSearchLabelLayout) width - 4.dpToPx(resources) else iconSize + 48.dpToPx(resources)
            if (desiredWidth < width) {
                val inset = ((width - desiredWidth) / 2).toInt()
                if (paddingLeft != inset || paddingRight != inset) {
                    setPadding(inset, paddingTop, inset, paddingBottom)
                }
            } else {
                if (paddingLeft != defaultPaddingLeft || paddingRight != defaultPaddingRight) {
                    setPadding(defaultPaddingLeft, paddingTop, defaultPaddingRight, paddingBottom)
                }
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override val isQuickLaunch get() = hasFlag(flags, SearchResultView.FLAG_QUICK_LAUNCH)
    override val titleText: CharSequence? get() = text

    override fun launch(): Boolean {
        ItemClickHandler.INSTANCE.onClick(this)
        return true
    }

    override fun bind(target: SearchTargetCompat, shortcuts: List<SearchTargetCompat>) {
        boundId = target.id
        flags = getFlags(target.extras)
        reset()
        setPrimeIconShapeForNextBind(PreferenceManager2.getInstance(context).iconShape.firstCached())
        setForceHideDot(true)

        val extras = target.extras
        val iconComponentKey = extras.getString(SearchResultView.EXTRA_ICON_COMPONENT_KEY)
            ?.let { ComponentKey.fromString(it) }
        when {
            target.searchAction != null -> {
                allowLongClick = false
                bindFromAction(target, iconComponentKey == null)
            }

            target.shortcutInfo != null -> {
                allowLongClick = true
                bindFromShortcutInfo(target.id, target.shortcutInfo)
            }

            else -> {
                allowLongClick = true
                val className = extras.getString("class").orEmpty()
                val componentName = ComponentName(target.packageName, className)
                bindFromApp(componentName, target.userHandle)
            }
        }
        if (iconComponentKey != null) {
            bindIconComponentKey(iconComponentKey)
        }
        // Bind may replace the drawable synchronously; reapply the fitted variant.
        setPrimeIconShape(PreferenceManager2.getInstance(context).iconShape.firstCached())
    }

    fun bind(target: SearchTargetCompat, callback: (info: ItemInfoWithIcon) -> Unit) {
        this.callback = callback
        bind(target, emptyList())
        // This line fixes icon clicks not working. ItemClickHandler currently can't open search actions, so we force it to fall back to the full row action for simplicity.
        setOnClickListener(if (target.searchAction != null) View.OnClickListener { (parent as View).callOnClick() } else this)
        if (!hasFlag(flags, SearchResultView.FLAG_HIDE_ICON)) {
            isVisible = true
            val lp = layoutParams as ViewGroup.MarginLayoutParams
            val size = iconSize + compoundDrawablePadding
            lp.width = size
            lp.height = size
            lp.marginStart = searchResultMargin
        } else {
            isInvisible = true
            val lp = layoutParams as ViewGroup.MarginLayoutParams
            lp.width = 0
            lp.marginStart = 0
        }
    }

    private fun bindFromAction(target: SearchTargetCompat, bindIcon: Boolean) {
        val action = target.searchAction ?: return
        val info = SearchActionItemInfo(
            action.icon,
            target.packageName,
            target.userHandle,
            action.title,
            true,
        )
        if (action.intent != null) {
            info.intent = action.intent
        }
        if (action.pendingIntent != null) {
            info.pendingIntent = action.pendingIntent
        }
        val extras = action.extras
        if (extras != null) {
            if (extras.getBoolean("should_start_for_result") || target.resultType == 16) {
                info.setFlags(SearchActionItemInfo.FLAG_SHOULD_START_FOR_RESULT)
            } else if (extras.getBoolean("should_start")) {
                info.setFlags(SearchActionItemInfo.FLAG_SHOULD_START)
            }
            if (extras.getBoolean("badge_with_package")) {
                info.setFlags(SearchActionItemInfo.FLAG_BADGE_WITH_PACKAGE)
            }
            if (extras.getBoolean("badge_with_component_name")) {
                info.setFlags(SearchActionItemInfo.FLAG_BADGE_WITH_COMPONENT_NAME)
            }
            if (extras.getBoolean("primary_icon_from_title")) {
                info.setFlags(SearchActionItemInfo.FLAG_PRIMARY_ICON_FROM_TITLE)
            }
        }
        notifyApplied(info)
        if (bindIcon) {
            val targetId = boundId
            Executors.MODEL_EXECUTOR.handler.postAtFrontOfQueue {
                populateSearchActionItemInfo(target, info)
                runOnMainThread {
                    if (boundId == targetId) {
                        applyFromItemInfoWithIcon(info)
                        setPrimeIconShape(PreferenceManager2.getInstance(context).iconShape.firstCached())
                        val engine = app.lawnchair.prime.search.PrimeSearchResultPreferences.WebEngine.entries.firstOrNull {
                            it.title == target.extras.getString("prime_web_engine")
                        }
                        if (engine != null) {
                            app.lawnchair.prime.search.PrimeWebIcons.load(context, engine,
                                app.lawnchair.prime.search.PrimeSearchResultPreferences.Surface.DRAWER,
                                app.lawnchair.prime.search.PrimeWebIcons.localResource(engine) != 0 ||
                                    app.lawnchair.prime.search.PrimeWebIcons.installedIcon(context, engine) != null) { bitmap ->
                                if (boundId == targetId) {
                                    LauncherIcons.obtain(context).use { li ->
                                        info.bitmap = li.createBadgedIconBitmap(android.graphics.drawable.BitmapDrawable(resources, bitmap), BaseIconFactory.IconOptions().setUser(info.user))
                                    }
                                    applyFromItemInfoWithIcon(info)
                                    setPrimeIconShape(PreferenceManager2.getInstance(context).iconShape.firstCached())
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun bindIconComponentKey(iconComponentKey: ComponentKey) {
        val appInfo = launcher.appsView.appsStore.getApp(iconComponentKey)
        if (appInfo == null) {
            isVisible = false
            return
        }
        icon = appInfo.newIcon(context, 0)
        // Component-key results use a direct drawable, so bind the app info
        // through BubbleTextView to enable the same fitted adaptive rendering.
        applyFromApplicationInfo(appInfo)
        setPrimeIconShape(PreferenceManager2.getInstance(context).iconShape.firstCached())
    }

    private fun bindFromApp(componentName: ComponentName, user: UserHandle) {
        val appInfo = launcher.appsView.appsStore.getApp(ComponentKey(componentName, user))
            ?: com.android.launcher3.model.PrimePinnedDrawerShortcuts.getEntries(context)
                .firstOrNull { it.componentName == componentName && it.user == user }
        if (appInfo == null) {
            isVisible = false
            return
        }
        applyFromApplicationInfo(appInfo)
        setPrimeIconShape(PreferenceManager2.getInstance(context).iconShape.firstCached())
        notifyApplied(appInfo)
    }

    private fun bindFromShortcutInfo(targetId: String, shortcutInfo: ShortcutInfo) {
        val si = WorkspaceItemInfo(shortcutInfo, launcher)
        si.container = LauncherSettings.Favorites.CONTAINER_ALL_APPS
        applyFromWorkspaceItem(si)
        setPrimeIconShape(PreferenceManager2.getInstance(context).iconShape.firstCached())
        notifyApplied(si)
        val cache = LauncherAppState.getInstance(launcher).iconCache
        Executors.MODEL_EXECUTOR.handler.postAtFrontOfQueue {
            cache.getShortcutIcon(si, shortcutInfo)
            runOnMainThread {
                if (boundId == targetId) {
                    applyFromWorkspaceItem(si)
                    setPrimeIconShape(PreferenceManager2.getInstance(context).iconShape.firstCached())
                }
            }
        }
    }

    private fun notifyApplied(info: ItemInfoWithIcon) {
        callback?.invoke(info)
        callback = null
    }

    override fun onClick(v: View) {
        ItemClickHandler.INSTANCE.onClick(v)
    }

    private fun populateSearchActionItemInfo(
        target: SearchTargetCompat,
        info: SearchActionItemInfo,
    ) {
        val action = target.searchAction!!
        LauncherIcons.obtain(context).use { li ->
            val engine = app.lawnchair.prime.search.PrimeSearchResultPreferences.WebEngine.entries.firstOrNull {
                it.title == target.extras.getString("prime_web_engine")
            }
            val installed = engine?.let { app.lawnchair.prime.search.PrimeWebIcons.installedIcon(context, it) }
            val localRes = engine?.let { app.lawnchair.prime.search.PrimeWebIcons.localResource(it) } ?: 0
            val icon = if (localRes != 0) android.graphics.drawable.Icon.createWithResource(context, localRes) else action.icon

            val packageIcon = getPackageIcon(target.packageName, target.userHandle)

            info.bitmap = when {
                installed != null -> li.createBadgedIconBitmap(installed, BaseIconFactory.IconOptions().setUser(info.user))
                engine != null && localRes == 0 ->
                    li.createIconBitmap(engine.title.take(1).uppercase(java.util.Locale.ROOT), packageIcon.color)

                info.hasFlags(SearchActionItemInfo.FLAG_PRIMARY_ICON_FROM_TITLE) ->
                    li.createIconBitmap("${info.title}", packageIcon.color)

                icon == null -> packageIcon

                else -> icon.loadDrawable(context)?.let { li.createBadgedIconBitmap(it, BaseIconFactory.IconOptions().setUser(info.user)) } ?: packageIcon
            }
            if (info.hasFlags(SearchActionItemInfo.FLAG_BADGE_WITH_COMPONENT_NAME) && target.extras.containsKey("class")) {
                try {
                    val iconProvider = IconProvider(context)
                    val componentName =
                        ComponentName(target.packageName, target.extras.getString("class")!!)
                    val activityInfo = context.packageManager.getActivityInfo(componentName, 0)
                    val activityIcon = iconProvider.getIcon(activityInfo)
                    val bitmap = li.createIconBitmap(activityIcon, 1f)
                    val bitmapInfo = BitmapInfo.of(bitmap, packageIcon.color)
                    // Lawnchair-TODO-Postmerge: AOSP removed it -- 393bc59246f0f88f62b9879000d57fde36cdb214
//                    info.bitmap = li.badgeBitmap(info.bitmap.icon, bitmapInfo)
                } catch (_: PackageManager.NameNotFoundException) {
                }
            } else if (info.hasFlags(SearchActionItemInfo.FLAG_BADGE_WITH_PACKAGE) && info.bitmap != packageIcon) {
//                info.bitmap = li.badgeBitmap(info.bitmap.icon, packageIcon)
            }
        }
    }

    private fun getPackageIcon(packageName: String, user: UserHandle): BitmapInfo {
        val las = LauncherAppState.getInstance(context)
        val info = PackageItemInfo(packageName, user)
        info.user = user
        las.iconCache.getTitleAndIcon(info, DEFAULT_LOOKUP_FLAG)
        return info.bitmap
    }

    override fun onLongClick(v: View): Boolean {
        if (!allowLongClick) {
            return false
        }
        return ItemLongClickListener.INSTANCE_ALL_APPS.onLongClick(v)
    }

    fun hasFlag(flag: Int) = hasFlag(flags, flag)
}
