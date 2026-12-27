/*
 * Copyright 2022, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair

import android.animation.AnimatorSet
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.util.Pair
import android.view.Display
import android.view.View
import android.view.ViewTreeObserver
import android.window.SplashScreen
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import app.lawnchair.LawnchairApp.Companion.showQuickstepWarningIfNecessary
import app.lawnchair.compat.LawnchairQuickstepCompat
import app.lawnchair.data.AppDatabase
import app.lawnchair.data.wallpaper.service.WallpaperService
import app.lawnchair.gestures.GestureController
import app.lawnchair.gestures.PrimeTiltController
import app.lawnchair.gestures.WorkspaceExtraGestureController
import app.lawnchair.gestures.VerticalSwipeTouchController
import app.lawnchair.gestures.config.GestureHandlerConfig
import app.lawnchair.gestures.ui.LawnchairShortcutActivity
import app.lawnchair.nexuslauncher.OverlayCallbackImpl
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.prime.drawer.PrimeDrawerTabsView
import app.lawnchair.prime.drawer.PrimeAppCategoriesShortcut
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.search.algorithms.PrimeSearchWarmup
import kotlinx.coroutines.delay
import app.lawnchair.root.RootHelperManager
import app.lawnchair.root.RootNotAvailableException
import app.lawnchair.theme.ThemeProvider
import app.lawnchair.theme.ThemeColorInvalidation
import app.lawnchair.ui.popup.LauncherOptionsPopup
import app.lawnchair.ui.popup.toLauncherOptions
import app.lawnchair.ui.popup.LawnchairShortcut
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.navigation.HomeScreen
import app.lawnchair.util.getThemedIconPacksInstalled
import app.lawnchair.util.unsafeLazy
import app.lawnchair.views.LawnchairFloatingSurfaceView
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.BaseActivity
import com.android.launcher3.BubbleTextView
import com.android.launcher3.GestureNavContract
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings.Favorites.CONTAINER_ALL_APPS_PREDICTION
import com.android.launcher3.LauncherSettings.Favorites.CONTAINER_HOTSEAT_PREDICTION
import com.android.launcher3.LauncherSettings.Favorites.CONTAINER_WIDGETS_PREDICTION
import com.android.launcher3.LauncherState
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.PredictedContainerInfo
import com.android.launcher3.popup.SystemShortcut
import com.android.launcher3.shortcuts.DeepShortcutView
import com.android.launcher3.statemanager.StateManager
import com.android.launcher3.statemanager.StateManager.StateHandler
import com.android.launcher3.uioverrides.QuickstepLauncher
import com.android.launcher3.uioverrides.states.AllAppsState
import com.android.launcher3.uioverrides.states.BackgroundAppState
import com.android.launcher3.uioverrides.states.OverviewState
import com.android.launcher3.util.ActivityOptionsWrapper
import com.android.launcher3.util.Executors
import com.android.launcher3.util.RunnableList
import com.android.launcher3.util.SystemUiController.UI_STATE_BASE_WINDOW
import com.android.launcher3.util.Themes
import com.android.launcher3.util.TouchController
import com.android.launcher3.views.ActivityContext
import com.android.launcher3.views.OptionsPopupView
import com.android.launcher3.views.OptionsPopupView.OptionItem
import com.android.launcher3.widget.LauncherWidgetHolder
import com.android.systemui.plugins.shared.LauncherOverlayManager
import com.android.systemui.shared.system.QuickStepContract
import com.kieronquinn.app.smartspacer.sdk.client.SmartspacerClient
import com.patrykmichalik.opto.core.onEach
import dev.kdrag0n.monet.theme.ColorScheme
import java.util.stream.Stream
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

class LawnchairLauncher : QuickstepLauncher() {
    private val defaultOverlay by unsafeLazy { OverlayCallbackImpl(this) }
    private val prefs by unsafeLazy { PreferenceManager.getInstance(this) }
    private val preferenceManager2 by unsafeLazy { PreferenceManager2.getInstance(this) }
    private var primeTiltController: PrimeTiltController? = null
    private val insetsController: WindowInsetsControllerCompat by lazy {
        val window = launcher.window
            ?: throw Exception("WindowInsetsControllerCompat not available.")
        WindowInsetsControllerCompat(window, rootView)
    }
    private val themeProvider by unsafeLazy { ThemeProvider.INSTANCE.get(this) }
    private val noStatusBarStateListener = object : StateManager.StateListener<LauncherState> {
        override fun onStateTransitionStart(toState: LauncherState) {
            if (toState is OverviewState) {
                insetsController.show(WindowInsetsCompat.Type.statusBars())
            }
        }
        override fun onStateTransitionComplete(finalState: LauncherState) {
            if (finalState !is OverviewState) {
                insetsController.hide(WindowInsetsCompat.Type.statusBars())
            }
        }
    }
    private val rememberPositionStateListener = object : StateManager.StateListener<LauncherState> {
        override fun onStateTransitionStart(toState: LauncherState) {
            if (toState is AllAppsState) {
                mAppsView.activeRecyclerView.restoreScrollPosition()
            }
        }
        override fun onStateTransitionComplete(finalState: LauncherState) {}
    }
    // A cancelled close gesture transitions back to ALL_APPS without ever reaching home.
    // Only apply the configured opening tab after the drawer has actually closed.
    private var primeDrawerFullyClosed = true
    private val primeDrawerTabsStateListener = object : StateManager.StateListener<LauncherState> {
        override fun onStateTransitionStart(toState: LauncherState) {
            if (toState is AllAppsState && primeDrawerFullyClosed && prefs.drawerTabsEnabled.get()) {
                findViewById<PrimeDrawerTabsView?>(R.id.prime_drawer_tabs)?.onDrawerOpening()
            }
        }

        override fun onStateTransitionComplete(finalState: LauncherState) {
            when (finalState) {
                is AllAppsState -> primeDrawerFullyClosed = false
                LauncherState.NORMAL -> primeDrawerFullyClosed = true
            }
        }
    }
    private val statusBarClockListener = object : StateManager.StateListener<LauncherState> {
        override fun onStateTransitionStart(toState: LauncherState) {
            when (toState) {
                is BackgroundAppState,
                is OverviewState,
                is AllAppsState,
                -> {
                    lawnchairAppOrNull?.restoreClockInStatusBar()
                }

                else -> {
                    workspace.updateStatusbarClock()
                }
            }
        }
        override fun onStateTransitionComplete(finalState: LauncherState) {}
    }
    private val clearSearchStateListener = object : StateManager.StateListener<LauncherState> {
        override fun onStateTransitionComplete(finalState: LauncherState) {
            if (finalState == LauncherState.NORMAL && mAppsView != null && mAppsView.isSearching) {
                mAppsView?.post {
                    mAppsView.reset(false, true)
                }
            }
        }
    }

    private var primeGlassBackdrop: app.lawnchair.theme.blur.HomeBackdrop? = null
    private var primeBackdropView: app.lawnchair.views.HomeBackdropView? = null
    private var glassWindowBlurListener: java.util.function.Consumer<Boolean>? = null
    private val glassStateListener = object : StateManager.StateListener<LauncherState> {
        override fun onStateTransitionStart(toState: LauncherState) {
            primeBackdropView?.setShown(toState !is OverviewState && toState !is BackgroundAppState, false)
        }
        override fun onStateTransitionComplete(finalState: LauncherState) {
            primeBackdropView?.setShown(finalState !is OverviewState && finalState !is BackgroundAppState, false)
            if (finalState != LauncherState.ALL_APPS) {
                appsView?.releasePrimeDrawerGlass()
                (scrimView as? app.lawnchair.views.LawnchairScrimView)?.clearPrimeDrawerGlass()
            }
        }
    }
    private lateinit var colorScheme: ColorScheme
    private var hasBackGesture = false
    private var returnToHomeScreenSettings = false
    private var lastPrimeNightMode = Configuration.UI_MODE_NIGHT_UNDEFINED

    val gestureController by unsafeLazy { GestureController(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        HomeScreenDiagnostics.initialize(this)
        HomeScreenDiagnostics.event(this, "activity.create restored=${savedInstanceState != null}")
        layoutInflater.factory2 = LawnchairLayoutFactory(this)
        super.onCreate(savedInstanceState)
        primeGlassBackdrop = app.lawnchair.theme.blur.HomeBackdrop.start(this)
        primeBackdropView = findViewById(R.id.prime_home_backdrop)
        primeGlassBackdrop?.onChanged = Runnable {
            primeBackdropView?.refresh()
            findViewById<PrimeDrawerTabsView?>(R.id.prime_drawer_tabs)?.refreshGlassLayers()
        }
        primeBackdropView?.refresh()
        if (prefs.primeGlassEnabled.get()) {
            stateManager.addStateListener(glassStateListener)
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                runCatching {
                    val listener = java.util.function.Consumer<Boolean> {
                        app.lawnchair.theme.blur.GlassDrawable.invalidateGlassHosts()
                        app.lawnchair.theme.blur.HomeBackdrop.notifyWindowBlurChanged()
                    }
                    getSystemService(android.view.WindowManager::class.java)
                        ?.addCrossWindowBlurEnabledListener(mainExecutor, listener)
                    glassWindowBlurListener = listener
                }
            }
        }
        openHomeScreenEditorFromSettings(intent)
        lastPrimeNightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK

        // Warm app-search matching keys after startup, without blocking first draw.
        // The model callback is cancelled with the launcher's lifecycle.
        lifecycleScope.launch {
            delay(750L)
            PrimeSearchWarmup.refresh(this@LawnchairLauncher)
        }

        prefs.launcherTheme.subscribeChanges(this, ::updateTheme)
        prefs.feedProvider.subscribeChanges(this, defaultOverlay::reconnect)
        preferenceManager2.enableFeed.get().distinctUntilChanged().onEach { enable ->
            defaultOverlay.setEnableFeed(enable)
        }.launchIn(scope = lifecycleScope)
        launcher.stateManager.addStateListener(clearSearchStateListener)
        launcher.stateManager.addStateListener(primeDrawerTabsStateListener)

        if (prefs.autoLaunchRoot.get()) {
            lifecycleScope.launch {
                try {
                    RootHelperManager.INSTANCE.get(this@LawnchairLauncher)
                } catch (_: RootNotAvailableException) {
                }
            }
        }

        preferenceManager2.showStatusBar.get().distinctUntilChanged().onEach {
            with(insetsController) {
                if (it) {
                    show(WindowInsetsCompat.Type.statusBars())
                } else {
                    hide(WindowInsetsCompat.Type.statusBars())
                }
            }
            with(launcher.stateManager) {
                if (it) {
                    removeStateListener(noStatusBarStateListener)
                } else {
                    addStateListener(noStatusBarStateListener)
                }
            }
        }.launchIn(scope = lifecycleScope)

        preferenceManager2.statusBarClock.get().distinctUntilChanged().onEach {
            with(launcher.stateManager) {
                if (it) {
                    addStateListener(statusBarClockListener)
                } else {
                    removeStateListener(statusBarClockListener)
                    // Make sure status bar clock is restored when the preference is toggled off
                    lawnchairAppOrNull?.restoreClockInStatusBar()
                }
            }
        }.launchIn(scope = lifecycleScope)
        preferenceManager2.rememberPosition.get().onEach {
            with(launcher.stateManager) {
                if (it) {
                    addStateListener(rememberPositionStateListener)
                } else {
                    removeStateListener(rememberPositionStateListener)
                }
            }
        }.launchIn(scope = lifecycleScope)

        prefs.overrideWindowCornerRadius.subscribeValues(this) {
            QuickStepContract.sHasCustomCornerRadius = it
        }
        prefs.windowCornerRadius.subscribeValues(this) {
            QuickStepContract.sCustomCornerRadius = it.toFloat()
        }
        val isWorkspaceDarkText = Themes.getAttrBoolean(this, R.attr.isWorkspaceDarkText)
        preferenceManager2.darkStatusBar.onEach(launchIn = lifecycleScope) { darkStatusBar ->
            systemUiController?.updateUiState(UI_STATE_BASE_WINDOW, isWorkspaceDarkText || darkStatusBar)
        }
        preferenceManager2.backPressGestureHandler.onEach(launchIn = lifecycleScope) { handler ->
            hasBackGesture = handler !is GestureHandlerConfig.NoOp
        }

        lifecycleScope.launch {
            LauncherOptionsPopup.restoreMissingPopupOptions(launcher)
            LauncherOptionsPopup.migrateLegacyPreferences(launcher)
        }

        // Handle update from version 12 Alpha 4 to version 12 Alpha 5.
        if (
            prefs.themedIcons.get() &&
            packageManager.getThemedIconPacksInstalled(this).isEmpty()
        ) {
            prefs.themedIcons.set(newValue = false)
        }

        colorScheme = themeProvider.colorScheme

        showQuickstepWarningIfNecessary()

        reloadIconsIfNeeded()

        AppDatabase.INSTANCE.get(this).checkpointSync()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        primeGlassBackdrop?.onWindowSizeChanged()
        val newNightMode = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (lastPrimeNightMode != newNightMode) {
            lastPrimeNightMode = newNightMode
            // Popup and legacy View colors are resolved when their themed views/drawables are
            // created. Recreate the launcher on a light/dark variant switch so those resources
            // cannot keep the previous configuration's colors.
            ThemeColorInvalidation.invalidate()
            // DeviceProfile owns the DotRenderer colors. A launcher recreation alone
            // can retain the old profile, leaving notification dots on the previous
            // light/dark variant. Refresh IDP before recreating the activity.
            com.android.launcher3.InvariantDeviceProfile.INSTANCE.get(this)
                .onConfigChanged(applicationContext)
            HomeScreenDiagnostics.event(this, "activity.recreate.request source=theme.variant")
            recreate()
        }
    }

    private var suppressNextPrimeSearchHomeTap = false

    override fun onNewIntent(intent: Intent?) {
        HomeScreenDiagnostics.event(this, "activity.newIntent home=${intent?.hasCategory(Intent.CATEGORY_HOME)}")
        // A second Home press should return to the workspace, not just hide
        // the keyboard while leaving the Prime Search dialog visible.
        if (intent?.action == Intent.ACTION_MAIN &&
            intent.hasCategory(Intent.CATEGORY_HOME)
        ) {
            if (app.lawnchair.prime.search.PrimeSearchOverlay.isShowing) {
                suppressNextPrimeSearchHomeTap = true
                app.lawnchair.prime.search.PrimeSearchOverlay.dismiss()
            }
        }
        if (intent != null && intent.action == LawnchairShortcutActivity.START_ACTION) {
            val handlerString = intent.getStringExtra(LawnchairShortcutActivity.EXTRA_HANDLER)
            val config = handlerString?.let { GestureHandlerConfig.fromString(it) }
            if (config != null && config.isExternallyInvokable()) {
                gestureController.handle(config)
            }
        }

        super.onNewIntent(intent)
        openHomeScreenEditorFromSettings(intent)
        // The Home callback runs synchronously from Launcher.onNewIntent.
        // Do not suppress an unrelated Home press if that callback was skipped.
        suppressNextPrimeSearchHomeTap = false
    }

    private fun openHomeScreenEditorFromSettings(request: Intent?) {
        if (request?.action != ACTION_EDIT_HOME_SCREEN_FROM_SETTINGS) return
        // Consume the request so recreating the launcher does not reopen the editor.
        request.action = null
        dragLayer.doOnPreDraw {
            if (isFinishing || isDestroyed) return@doOnPreDraw
            if (preferenceManager2.lockHomeScreen.firstCached()) {
                startActivity(PreferenceActivity.createIntent(this, HomeScreen))
                return@doOnPreDraw
            }
            returnToHomeScreenSettings = true
            stateManager.goToState(LauncherState.EDIT_MODE)
        }
    }

    override fun collectStateHandlers(out: MutableList<StateHandler<LauncherState>>) {
        super.collectStateHandlers(out)
        out.add(SearchBarStateHandler(this))
    }

    override fun getAllAppsItemLongClickListener(): View.OnLongClickListener {
        return View.OnLongClickListener { view ->
            if (view is FolderIcon && view.mInfo.id != ItemInfo.NO_ID) {
                LawnchairShortcut.showAppDrawerFolderPopup(this, view)
            } else {
                super.getAllAppsItemLongClickListener().onLongClick(view)
            }
        }
    }

    override fun getSupportedShortcuts(container: Int): Stream<SystemShortcut.Factory<*>> = Stream.concat(
        super.getSupportedShortcuts(container),
        Stream.concat(
            Stream.of(LawnchairShortcut.UNINSTALL, LawnchairShortcut.CUSTOMIZE, LawnchairShortcut.OPEN_IN_STORE, PrimeAppCategoriesShortcut.FACTORY),
            Stream.of(LawnchairShortcut.PAUSE_APPS),
        ),
    )

    fun updateTheme() {
        ThemeColorInvalidation.invalidate()
        if (themeProvider.colorScheme != colorScheme) {
            HomeScreenDiagnostics.event(this, "activity.recreate.request source=theme.update")
            recreate()
        } else {
            mWallpaperThemeManager.updateTheme()
        }
    }

    override fun onStateBack() {
        val searchInput = mAppsView?.searchUiManager?.editText
        val isSearching = mAppsView?.isSearching == true || searchInput?.hasFocus() == true
        if (isSearching) {
            mAppsView?.searchUiManager?.resetSearch()
            allAppsController.animateAllAppsToNoScale()
        } else {
            super.onStateBack()
        }
    }

    override fun createTouchControllers(): Array<TouchController> {
        val verticalSwipeController = VerticalSwipeTouchController(this, gestureController)
        return arrayOf<TouchController>(WorkspaceExtraGestureController(this, gestureController), verticalSwipeController) + super.createTouchControllers()
    }

    override fun handleHomeTap() {
        if (suppressNextPrimeSearchHomeTap) {
            suppressNextPrimeSearchHomeTap = false
            return
        }
        gestureController.onHomePressed()
    }

    override fun onBackPressed() {
        if (app.lawnchair.prime.search.PrimeSearchOverlay.isShowing) {
            app.lawnchair.prime.search.PrimeSearchOverlay.dismiss()
            return
        }
        super.onBackPressed()
    }

    fun bindItems(items: List<ItemInfo>, forceAnimateIcons: Boolean) {
        // pE-TODO(QPR1): Note: null is modelWriter + bindItems override something
        val inflatedItems = items.map { i ->
            Pair.create(
                i,
                itemInflater?.inflateItem(
                    i,
                    null,
                ),
            )
        }.toList()
        bindInflatedItems(inflatedItems, if (forceAnimateIcons) AnimatorSet() else null)
    }

    override fun handleGestureContract(intent: Intent) {
        if (!LawnchairApp.isRecentsEnabled && prefs.enableGnc.get()) {
            val gnc = GestureNavContract.fromIntent(intent)
            if (gnc != null) {
                AbstractFloatingView.closeOpenViews(
                    this,
                    false,
                    AbstractFloatingView.TYPE_ICON_SURFACE,
                )
                LawnchairFloatingSurfaceView.show(this, gnc)
            }
        }
    }

    override fun onUiChangedWhileSleeping() {
        if (Utilities.ATLEAST_S) {
            super.onUiChangedWhileSleeping()
        }
    }

    override fun showDefaultOptions(x: Float, y: Float) {
        // Refresh the DataStore snapshot before consulting the popup option.
        preferenceManager2.refreshCachedPreferencesForGrid()
        val showWallpaperCarousel = preferenceManager2.launcherPopupOrder.firstCached()
            .toLauncherOptions()
            .any { it.identifier == "carousel" && it.isEnabled }

        if (showWallpaperCarousel) {
            show<LawnchairLauncher>(
                this,
                getPopupTarget(x, y),
                OptionsPopupView.getOptions(this),
            )
        } else {
            super.showDefaultOptions(x, y)
        }
    }

    private fun <T> show(
        activityContext: ActivityContext?,
        targetRect: RectF,
        items: List<OptionItem>,
        shouldAddArrow: Boolean = false,
        width: Int = 0,
    ): OptionsPopupView<T>? where T : Context?, T : ActivityContext? {
        if (activityContext == null) return null

        // The carousel is explicitly enabled by the caller. Always inflate its
        // container; wallpaper history may still be loading or initially empty.
        val layout = R.layout.wallpaper_options_popup

        val popup = activityContext.layoutInflater.inflate(layout, activityContext.dragLayer, false) as OptionsPopupView<T>
        // This carousel path bypasses OptionsPopupView.show(), so it must set
        // the same workspace theme roles explicitly before ArrowPopup.show().
        popup.setPrimePopupRoles(
            app.lawnchair.theme.ThemeColorRole.HOME_POPUP_BACKGROUND,
            app.lawnchair.theme.ThemeColorRole.HOME_POPUP_TEXT,
            app.lawnchair.theme.ThemeColorRole.HOME_POPUP_ICON,
        )
        com.android.launcher3.PrimeDebugLog.popup(
            this,
            "carousel popup roles background=" + String.format("#%08X", popup.mColors[0]) +
                " text=" + String.format("#%08X", popup.primePopupTextColor) +
                " icon=" + String.format("#%08X", popup.primePopupIconColor),
        )
        popup.setTargetRect(targetRect)
        popup.setShouldAddArrow(shouldAddArrow)

        for (item in items) {
            val deepLayout = R.layout.wallpaper_options_popup_item

            val view = popup.inflateAndAdd<DeepShortcutView>(deepLayout, popup)
            if (width > 0) view.layoutParams.width = width
            view.iconView.setBackgroundDrawable(item.icon)
            item.icon?.mutate()?.setTint(popup.primePopupIconColor)
            view.bubbleText.setTextColor(popup.primePopupTextColor)
            view.bubbleText.text = item.label
            view.setOnClickListener(popup)
            view.setOnLongClickListener(popup)
            popup.mItemMap[view] = item
        }

        popup.show()
        com.android.launcher3.PrimeDebugLog.popup(
            this,
            "carousel popup shown children=" + popup.childCount +
                " rows=" + popup.mItemMap.size +
                " background=" + String.format("#%08X", popup.mColors[0]),
        )
        return popup
    }

    fun createAppWidgetHolder(): LauncherWidgetHolder {
        val holder = LauncherWidgetHolder.newInstance(this)
        holder.setAppWidgetRemovedCallback { appWidgetId ->
            workspace.removeWidget(appWidgetId)
        }
        return holder
    }

    override fun makeDefaultActivityOptions(splashScreenStyle: Int): ActivityOptionsWrapper {
        val callbacks = RunnableList()
        val options = if (Utilities.ATLEAST_Q) {
            LawnchairQuickstepCompat.activityOptionsCompat.makeCustomAnimation(
                this,
                0,
                0,
                Executors.MAIN_EXECUTOR.handler,
                null,
            ) {
                callbacks.executeAllAndDestroy()
            }
        } else {
            ActivityOptions.makeBasic()
        }
        if (Utilities.ATLEAST_T) {
            options.splashScreenStyle = splashScreenStyle
        }

        Utilities.allowBGLaunch(options)
        return ActivityOptionsWrapper(options, callbacks)
    }

    override fun getActivityLaunchOptions(v: View?, item: ItemInfo?): ActivityOptionsWrapper {
        return runCatching {
            super.getActivityLaunchOptions(v, item)
        }.getOrElse {
            getActivityLaunchOptionsDefault(v)
        }
    }

    private fun getActivityLaunchOptionsDefault(v: View?): ActivityOptionsWrapper {
        var left = 0
        var top = 0
        var width = v!!.measuredWidth
        var height = v.measuredHeight
        if (v is BubbleTextView) {
            // Launch from center of icon, not entire view
            val icon: Drawable? = v.icon
            if (icon != null) {
                val bounds = icon.bounds
                left = (width - bounds.width()) / 2
                top = v.paddingTop
                width = bounds.width()
                height = bounds.height()
            }
        }
        val options = Utilities.allowBGLaunch(
            ActivityOptions.makeClipRevealAnimation(
                v,
                left,
                top,
                width,
                height,
            ),
        )
        if (Utilities.ATLEAST_T) {
            options.splashScreenStyle = SplashScreen.SPLASH_SCREEN_STYLE_ICON
        }
        options.launchDisplayId = if (v.display != null) v.display.displayId else Display.DEFAULT_DISPLAY
        val callback = RunnableList()
        // Nothing reports the end of this animation, so the callbacks run when the launcher is back.
        addEventCallback(EVENT_RESUMED, callback::executeAllAndDestroy)
        return ActivityOptionsWrapper(options, callback)
    }

    override fun onStop() {
        HomeScreenDiagnostics.event(this, "activity.stop finishing=$isFinishing changingConfig=$isChangingConfigurations")
        HomeScreenDiagnostics.memory(this, "stop", true)
        super.onStop()
    }

    override fun onPause() {
        primeTiltController?.stop()
        HomeScreenDiagnostics.pause(this)
        // Snapshot workspace page count before the settings activity takes focus.
        getSharedPreferences("prime_workspace_gestures", Context.MODE_PRIVATE)
            .edit()
            .putInt("page_count", workspace?.childCount ?: 1)
            .apply()
        super.onPause()
    }

    override fun onResume() {
        HomeScreenDiagnostics.resume(this)
        super.onResume()
        primeGlassBackdrop?.onResume()
        if (primeTiltController == null) primeTiltController = PrimeTiltController(this)
        primeTiltController?.start()
        restartIfPending()
        refreshPredictionContainersFromModel()
        HomeScreenDiagnostics.observe(this)

        dragLayer.viewTreeObserver.addOnDrawListener(
            object : ViewTreeObserver.OnDrawListener {
                private var handled = false

                override fun onDraw() {
                    if (handled) {
                        return
                    }
                    handled = true

                    dragLayer.post {
                        dragLayer.viewTreeObserver.removeOnDrawListener(this)
                        // Drop stuck All Apps RenderEffect on icons after returning home.
                        depthController.clearStuckBlurOnResumeIfHome()
                    }
                }
            },
        )
    }

    override fun finishBindingItems(pagesBoundFirst: com.android.launcher3.util.IntSet?) {
        super.finishBindingItems(pagesBoundFirst)
        primeTiltController?.refresh()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        primeTiltController?.refresh()
    }

    override fun onStateSetEnd(state: LauncherState) {
        super.onStateSetEnd(state)
        primeTiltController?.refresh()
        if (returnToHomeScreenSettings && state != LauncherState.EDIT_MODE) {
            returnToHomeScreenSettings = false
            if (state == LauncherState.NORMAL && hasBeenResumed()) {
                startActivity(PreferenceActivity.createIntent(this, HomeScreen))
            }
        }
        refreshPredictionContainersFromModel()
    }

    override fun onDestroy() {
        stateManager.removeStateListener(glassStateListener)
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            glassWindowBlurListener?.let { listener ->
                runCatching {
                    getSystemService(android.view.WindowManager::class.java)
                        ?.removeCrossWindowBlurEnabledListener(listener)
                }
            }
        }
        glassWindowBlurListener = null
        app.lawnchair.theme.blur.ContentBackdrop.releaseAll()
        app.lawnchair.theme.blur.HomeBackdrop.stop(primeGlassBackdrop)
        primeGlassBackdrop = null
        primeTiltController?.stop()
        primeTiltController = null
        HomeScreenDiagnostics.event(this, "activity.destroy changingConfig=$isChangingConfigurations finishing=$isFinishing taskId=$taskId")
        HomeScreenDiagnostics.memory(this, "destroy", true)
        super.onDestroy()
        // Only actually closes if required, safe to call if not enabled
        SmartspacerClient.close()
    }

    override fun getDefaultOverlay(): LauncherOverlayManager = defaultOverlay

    fun recreateIfNotScheduled() {
        if (sRestartFlags == 0) {
            HomeScreenDiagnostics.event(this, "activity.recreate.request source=recreateIfNotScheduled")
            recreate()
        }
    }

    private fun restartIfPending() {
        when {
            sRestartFlags and FLAG_RESTART != 0 -> lawnchairAppOrNull?.restart(false)

            sRestartFlags and FLAG_RECREATE != 0 -> {
                sRestartFlags = 0
                HomeScreenDiagnostics.event(this, "activity.recreate.request source=restart.pending")
                recreate()
            }
        }
    }

    private fun refreshPredictionContainersFromModel() {
        LauncherAppState.getInstance(this).model.loadAsync { dataModel ->
            if (dataModel == null || isDestroyed) return@loadAsync

            val predictedContainers = synchronized(dataModel) {
                listOf(
                    dataModel.itemsIdMap[CONTAINER_ALL_APPS_PREDICTION] as? PredictedContainerInfo,
                    dataModel.itemsIdMap[CONTAINER_HOTSEAT_PREDICTION] as? PredictedContainerInfo,
                    dataModel.itemsIdMap[CONTAINER_WIDGETS_PREDICTION] as? PredictedContainerInfo,
                ).filterNotNull()
            }

            Executors.MAIN_EXECUTOR.execute {
                if (isDestroyed) return@execute
                predictedContainers.forEach(::bindPredictedContainerInfo)
            }
        }
    }

    /**
     * Reloads app icons if there is an active icon pack & [PreferenceManager2.alwaysReloadIcons] is enabled.
     */
    private fun reloadIconsIfNeeded() {
        if (
            preferenceManager2.alwaysReloadIcons.firstCached()
        ) {
            LauncherAppState.getInstance(this).model.reloadIfActive()
        }
    }

    companion object {
        private const val FLAG_RECREATE = 1 shl 0
        private const val FLAG_RESTART = 1 shl 1
        private const val ACTION_EDIT_HOME_SCREEN_FROM_SETTINGS =
            "app.lawnchair.action.EDIT_HOME_SCREEN_FROM_SETTINGS"

        fun createHomeScreenEditorIntent(context: Context): Intent =
            Intent(context, LawnchairLauncher::class.java).setAction(ACTION_EDIT_HOME_SCREEN_FROM_SETTINGS)

        var sRestartFlags = 0

        val instance get() = LawnchairApp.launcher
    }
}

val Context.launcher: LawnchairLauncher
    get() = BaseActivity.fromContext(this)

val Context.launcherNullable: LawnchairLauncher? get() = try {
    launcher
} catch (_: IllegalArgumentException) {
    null
}
