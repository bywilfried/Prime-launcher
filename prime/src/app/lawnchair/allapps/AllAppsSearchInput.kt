package app.lawnchair.allapps

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.provider.SearchRecentSuggestions
import android.text.Selection
import android.text.SpannableStringBuilder
import android.text.Spanned.SPAN_POINT_MARK
import android.text.method.TextKeyListener
import android.text.style.ForegroundColorSpan
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.ViewTreeObserver.OnGlobalFocusChangeListener
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.ViewCompat
import androidx.core.view.isGone
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.widget.addTextChangedListener
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.lifecycle.lifecycleScope
import app.lawnchair.launcher
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.asState
import app.lawnchair.preferences2.firstCached
import app.lawnchair.qsb.LawnQsbLayout.Companion.getLensIntent
import app.lawnchair.qsb.LawnQsbLayout.Companion.getSearchProvider
import app.lawnchair.qsb.LawnQsbLayout.Companion.getVoiceIntent
import app.lawnchair.qsb.LawnQsbUi
import app.lawnchair.qsb.QsbActions
import app.lawnchair.qsb.QsbIconId
import app.lawnchair.qsb.QsbIconState
import app.lawnchair.qsb.ThemingMethod
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.destinations.SearchRoute
import app.lawnchair.ui.preferences.navigation.Search
import app.lawnchair.qsb.buildQsbStyle
import app.lawnchair.theme.blur.BlurTokens
import app.lawnchair.theme.blur.GlassDrawable
import app.lawnchair.qsb.providers.Google
import app.lawnchair.qsb.providers.PixelSearch
import app.lawnchair.qsb.rememberAllAppsQsbState
import app.lawnchair.search.LawnchairRecentSuggestionProvider
import app.lawnchair.search.algorithms.LawnchairSearchAlgorithm
import app.lawnchair.theme.ThemeColorRole
import app.lawnchair.theme.ThemeColors
import app.lawnchair.theme.ThemeProfile
import app.lawnchair.theme.effectiveThemeVariant
import app.lawnchair.theme.color.tokens.ColorTokens
import app.lawnchair.ui.theme.LawnchairTheme
import app.lawnchair.util.ProvideLifecycleState
import com.android.launcher3.DeviceProfile
import com.android.launcher3.DeviceProfile.OnDeviceProfileChangeListener
import com.android.launcher3.Insettable
import com.android.launcher3.InvariantDeviceProfile.OnIDPChangeListener
import com.android.launcher3.LauncherState
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.allapps.ActivityAllAppsContainerView
import com.android.launcher3.allapps.AllAppsStore
import com.android.launcher3.allapps.BaseAllAppsAdapter.AdapterItem
import com.android.launcher3.allapps.SearchUiManager
import com.android.launcher3.allapps.search.AllAppsSearchBarController
import com.android.launcher3.search.SearchCallback
import com.android.launcher3.util.Themes
import com.android.systemui.shared.system.BlurUtils
import java.util.Locale
import kotlin.math.max
import kotlinx.coroutines.launch

class AllAppsSearchInput(context: Context, attrs: AttributeSet?) :
    FrameLayout(context, attrs),
    Insettable,
    OnIDPChangeListener,
    OnDeviceProfileChangeListener,
    SearchUiManager,
    SearchCallback<AdapterItem>,
    AllAppsStore.OnUpdateListener,
    ViewTreeObserver.OnGlobalLayoutListener {

    private lateinit var hint: TextView
    private lateinit var input: FallbackSearchInputView
    private lateinit var qsbShell: ComposeView

    private val qsbMarginTopAdjusting = resources.getDimensionPixelSize(R.dimen.qsb_margin_top_adjusting)
    private val allAppsSearchVerticalOffset = resources.getDimensionPixelSize(R.dimen.all_apps_search_vertical_offset)

    private val launcher = context.launcher
    private val searchBarController = AllAppsSearchBarController()
    private val searchQueryBuilder = SpannableStringBuilder().apply {
        Selection.setSelection(this, 0)
    }

    private lateinit var apps: LawnchairAlphabeticalAppsList<*>
    private lateinit var appsView: ActivityAllAppsContainerView<*>
    private var searchAlgorithm: LawnchairSearchAlgorithm? = null
    private var detailCallback: ((String, ArrayList<AdapterItem>?) -> Unit)? = null
    private var savedQuery: String? = null
    private var categoryBackHandler: (() -> Unit)? = null

    fun beginCategorySearch(
        callback: (String, ArrayList<AdapterItem>?) -> Unit,
        onBack: () -> Unit,
    ) {
        savedQuery = input.text?.toString().orEmpty()
        detailCallback = callback
        categoryBackHandler = onBack
        input.setOnBackKeyListener {
            categoryBackHandler?.invoke()
            true
        }
        input.removeCallbacks(showKeyboardRunnable)
        // Preserve the global query visually when entering category detail.
        // Subsequent edits are routed to the detail callback, not the compact list.
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
            ?.hideSoftInputFromWindow(input.windowToken, 0)
        input.clearFocus()
    }

    fun endCategorySearch() {
        val previous = savedQuery ?: return
        detailCallback = null
        categoryBackHandler = null
        input.setOnBackKeyListener(searchBarController)
        savedQuery = null
        input.removeCallbacks(showKeyboardRunnable)
        input.clearFocus()
        if (input.text?.toString() != previous) input.setText(previous)
    }

    private val inCategorySearch: Boolean get() = savedQuery != null


    private var isDirectFocus = false
    private var focusedResultTitle = ""
    private var canShowHint = false
    private var queryEmpty by mutableStateOf(true)

    private var bgAlphaState by mutableFloatStateOf(1f)
    private val supportBlur = BlurUtils.supportsBlursOnWindows()
    private val bgAlphaAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 300
        interpolator = DecelerateInterpolator()
    }
    private var bgVisible = true
    private var bgAlpha = 1f
    private val suggestionsRecent = SearchRecentSuggestions(launcher, LawnchairRecentSuggestionProvider.AUTHORITY, LawnchairRecentSuggestionProvider.MODE)
    private val prefs = PreferenceManager.getInstance(launcher)
    private val prefs2 = PreferenceManager2.getInstance(launcher)

    private var initialPaddingLeft: Int = 0
    private var initialPaddingRight: Int = 0
    private var paddingAnimator: ValueAnimator? = null
    private val showKeyboardRunnable = Runnable {
        if (input.isAttachedToWindow && input.isShown && input.hasFocus() && !input.isResetting) {
            input.showKeyboard()
        }
    }
    private var hideSearchBar = false

    override fun onFinishInflate() {
        super.onFinishInflate()

        setupPadding()
        bgAlphaAnimator.addUpdateListener { updateBgAlpha() }

        hint = ViewCompat.requireViewById(this, R.id.hint)

        input = ViewCompat.requireViewById(this, R.id.input)
        input.applyPrimeSearchTheme()

        qsbShell = ViewCompat.requireViewById(this, R.id.qsb_shell)

        qsbShell.apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)

            setContent {
                var isFocused by remember(input) { mutableStateOf(input.hasFocus()) }

                // Yes, this is a bit hacky, but it's the only way to ensure that
                // we can check if the input has focus in Compose without wrestling
                // with multiple global variables or state changes
                DisposableEffect(input) {
                    val focusListener = OnGlobalFocusChangeListener { _, _ ->
                        isFocused = input.hasFocus()
                    }

                    val observer = input.viewTreeObserver
                    observer.addOnGlobalFocusChangeListener(focusListener)

                    onDispose {
                        if (observer.isAlive) {
                            observer.removeOnGlobalFocusChangeListener(focusListener)
                        }
                    }
                }

                val searchProviderPref by prefs2.hotseatQsbProvider.asState()
                val searchProvider = remember(searchProviderPref, context) {
                    getSearchProvider(context, searchProviderPref)
                }
                val themedQsb by prefs2.themedHotseatQsb.asState()
                val shouldShowIcons by prefs2.matchHotseatQsbStyle.asState()

                val supportsLens = searchProvider == Google || searchProvider == PixelSearch
                val voiceIntent = remember(searchProvider, context) {
                    getVoiceIntent(searchProvider, context)
                }
                val lensIntent = remember(supportsLens, context) {
                    if (supportsLens) getLensIntent(context) else null
                }

                val state = rememberAllAppsQsbState(
                    searchProvider = searchProvider,
                    themed = themedQsb,
                    shouldShowIcons = shouldShowIcons,
                    queryEmpty = queryEmpty,
                    showMic = voiceIntent != null,
                    showLens = lensIntent != null,
                )

                val drawerQsbState = state.copy(
                    endIcons = if (queryEmpty) {
                        listOf(QsbIconState(
                            id = QsbIconId.SETTINGS,
                            resId = R.drawable.ic_prime_search_settings_outline,
                            themed = true,
                            method = ThemingMethod.TINT,
                            contentDescription = "Paramètres de recherche du tiroir",
                        ))
                    } else {
                        state.endIcons.filter { it.id == QsbIconId.CLEAR }
                    },
                )

                val profile = ThemeProfile.current(context)
                val variant = context.effectiveThemeVariant()
                val backgroundColor = ThemeColors.resolve(
                    context,
                    profile,
                    if (isFocused || !queryEmpty) {
                        ThemeColorRole.DRAWER_SEARCH_BACKGROUND_ACTIVE
                    } else {
                        ThemeColorRole.DRAWER_SEARCH_BACKGROUND_INACTIVE
                    },
                    variant,
                )
                val borderColor = ThemeColors.resolve(
                    context,
                    profile,
                    ThemeColorRole.DRAWER_SEARCH_BORDER,
                    variant,
                )

                val iconOverride = app.lawnchair.theme.ThemeColorOverrides(context)
                    .get(profile, variant, ThemeColorRole.DRAWER_SEARCH_ICON)
                val iconTint = if (iconOverride == app.lawnchair.theme.color.ColorOption.Default) null
                    else ThemeColors.resolve(context, profile, ThemeColorRole.DRAWER_SEARCH_ICON, variant)
                val borderOverride = app.lawnchair.theme.ThemeColorOverrides(context)
                    .get(profile, variant, ThemeColorRole.DRAWER_SEARCH_BORDER)

                val backgroundAlpha by animateIntAsState(
                    100,
                )

                val glassBackground = remember(context) {
                    BlurTokens.wrap(context, app.lawnchair.blur.GlassSurface.SEARCH,
                        android.graphics.drawable.GradientDrawable(), false, true) as? GlassDrawable
                }
                // Ignore other theme attributes to preserve existing behavior
                val style = buildQsbStyle(
                    context = context,
                    themed = themedQsb,
                    backgroundColor = backgroundColor,
                    backgroundAlpha = if (glassBackground != null) 0 else backgroundAlpha,
                    cornerRadius = 1f,
                    strokeColor = borderColor,
                    // Preserve Legacy's borderless search bar geometry. The semantic border
                    // color is resolved now and is ready for styles/modes that expose a stroke.
                    strokeWidth = if (borderOverride == app.lawnchair.theme.color.ColorOption.Default)
                        0f else context.resources.displayMetrics.density,
                ).copy(iconTint = iconTint)

                val actions = QsbActions(
                    onQsbClick = {
                        if (input.text.isNullOrEmpty()) {
                            searchAlgorithm?.doZeroStateSearch(this@AllAppsSearchInput)
                        }
                        input.requestFocus()
                        postShowKeyboard()
                    },
                    onStartIconClick = if (shouldShowIcons) {
                        {
                            val launcher = context.launcher
                            launcher.lifecycleScope.launch {
                                searchProvider.launch(launcher)
                            }
                        }
                    } else {
                        null
                    },
                    onEndIconClick = { id ->
                        when (id) {
                            QsbIconId.MIC -> voiceIntent?.let { context.startActivity(it) }

                            QsbIconId.LENS -> lensIntent?.let { context.startActivity(it) }

                            QsbIconId.SETTINGS -> {
                                context.startActivity(PreferenceActivity.createIntent(
                                    context, Search(SearchRoute.DRAWER_SEARCH),
                                ))
                            }

                            QsbIconId.CLEAR -> {
                                input.reset()
                                searchAlgorithm?.doZeroStateSearch(this@AllAppsSearchInput)
                                updateHint()
                            }

                            else -> Unit
                        }
                    },
                )

                if (glassBackground != null) {
                    SideEffect {
                        glassBackground.setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(backgroundColor, 255))
                        glassBackground.cornerRadius = style.cornerRadiusPx
                        glassBackground.setFade(backgroundAlpha / 100f)
                        if (qsbShell.background !== glassBackground) {
                            BlurTokens.releaseBackground(qsbShell)
                            qsbShell.background = glassBackground
                        }
                    }
                }
                LawnchairTheme {
                    ProvideLifecycleState {
                        LawnQsbUi(
                            state = drawerQsbState,
                            style = style,
                            actions = actions,
                        )
                    }
                }
            }
        }

        // Stop Compose QSB from disappearing
        // https://stackoverflow.com/questions/72781705/jetpack-compose-view-not-drawing-when-coming-back-to-fragment/77496737#77496737
        qsbShell.addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                requestLayout()
                qsbShell.disposeComposition()
            }
            override fun onViewDetachedFromWindow(v: View) {
                qsbShell.disposeComposition()
            }
        })

        // Activate zero search on tap
        @SuppressLint("ClickableViewAccessibility")
        input.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN && !input.hasFocus()) {
                setDirectFocus(true)
            }
            false
        }

        input.onFocusChangeListener = { _, hasFocus ->
            app.lawnchair.search.PrimeSearchTrace.record("drawer focus=$hasFocus len=${input.text?.length ?: 0}")
            if (hasFocus) {
                // A focused, empty drawer search field should be truly blank.
                // Keep the idle search-bar label managed by the unfocused QSB.
                input.hint = ""
                hint.text = ""
                hint.isInvisible = true

                if (isDirectFocus) {
                    // The apps list can transfer focus during a rebind. Defer empty search
                    // until its replacement is attached, and never overwrite a typed query.
                    if (input.text.isNullOrEmpty()) {
                        input.post {
                            if (input.isAttachedToWindow && input.hasFocus() && input.text.isNullOrEmpty()) {
                                searchAlgorithm?.doZeroStateSearch(this@AllAppsSearchInput)
                            }
                        }
                    }
                    setDirectFocus(false)
                    postShowKeyboard()
                }

                setBackgroundVisibility(false, 0f)
                animateHintVisibility(false)
                animatePadding(initialPaddingLeft / 2, initialPaddingRight / 2)
            } else {
                input.removeCallbacks(showKeyboardRunnable)
                setBackgroundVisibility(true, 1f)
                animateHintVisibility(false)
                if (prefs.searchResulRecentSuggestion.get()) {
                    val query = editText.text.toString()
                    suggestionsRecent.saveRecentQuery(query, null)
                }

                if (input.text.isNullOrEmpty()) {
                    animatePadding(initialPaddingLeft, initialPaddingRight)
                }
                focusedResultTitle = ""
                input.setHint("")
                hint.text = ""
            }

            if (::appsView.isInitialized) {
                appsView.mSearchRecyclerView.invalidate()
            }
        }

        input.addTextChangedListener(
            beforeTextChanged = { _, _, _, _ ->
                hint.isInvisible = true
            },
            afterTextChanged = {
                updateHint()
                if (!inCategorySearch && input.text.isNullOrEmpty() && input.hasFocus() && !input.isResetting) {
                    searchAlgorithm?.doZeroStateSearch(this)
                }
                if (input.text.toString() == "/lawnchairdebug") {
                    val enableDebugMenu = prefs.enableDebugMenu
                    enableDebugMenu.set(!enableDebugMenu.get())
                    launcher.stateManager.goToState(LauncherState.NORMAL)
                }

                val isEmpty = it.isNullOrEmpty()
                if (isEmpty && !input.hasFocus()) {
                    animatePadding(initialPaddingLeft, initialPaddingRight)
                }
                queryEmpty = isEmpty
                if (!isEmpty) updateDrawerTabsSearchVisibility(true)
            },
        )

        hideSearchBar = prefs2.hideAppDrawerSearchBar.firstCached()
        if (hideSearchBar) {
            // GONE so top margin/height do not reserve empty space above the app list.
            isGone = true
            layoutParams.height = 0
        }
    }

    private fun setupPadding(dp: DeviceProfile = launcher.deviceProfile) {
        paddingAnimator?.cancel()
        paddingAnimator = null
        val padding = dp.getAllAppsIconStartMargin(context)
        initialPaddingLeft = padding
        initialPaddingRight = padding
        val active = ::input.isInitialized && (input.hasFocus() || !input.text.isNullOrEmpty())
        val effectivePadding = if (active) padding / 2 else padding
        setPadding(effectivePadding, paddingTop, effectivePadding, paddingBottom)
    }

    private fun animateHintVisibility(visible: Boolean) {
        val targetAlpha = if (visible) 1f else 0f
        val duration = if (visible) 300L else 200L

        if (visible) {
            hint.alpha = 0f
            hint.isVisible = true
        }

        hint.animate()
            .alpha(targetAlpha)
            .setDuration(duration)
            .setInterpolator(FastOutSlowInInterpolator())
            .withEndAction {
                if (!visible) hint.isVisible = false
            }
            .start()
    }

    private fun animatePadding(newPaddingLeft: Int, newPaddingRight: Int) {
        paddingAnimator?.cancel()
        paddingAnimator = null
        val currentPaddingLeft = paddingLeft
        val currentPaddingRight = paddingRight
        if (currentPaddingLeft == newPaddingLeft && currentPaddingRight == newPaddingRight) return

        paddingAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 300
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener { animation ->
                val fraction = animation.animatedFraction
                val leftPadding = currentPaddingLeft + (newPaddingLeft - currentPaddingLeft) * fraction
                val rightPadding = currentPaddingRight + (newPaddingRight - currentPaddingRight) * fraction
                setPadding(leftPadding.toInt(), paddingTop, rightPadding.toInt(), paddingBottom)
            }
            start()
        }
    }

    override fun setFocusedResultTitle(title: CharSequence?, sub: CharSequence?, showArrow: Boolean) {
        // Search suggestions remain in the result list, never inline in the editor.
        focusedResultTitle = ""
        hint.text = ""
        hint.isInvisible = true
    }

    override fun refreshResults() {
        onAppsUpdated()
    }

    private fun updateHint() {
        // Do not append the focused result title to the user's actual query.
        hint.text = ""
        hint.isInvisible = true
    }

    override fun onGlobalLayout() {
        app.lawnchair.search.PrimeSearchTrace.record("drawer layout height=$height inputHeight=${input.height} focused=${input.hasFocus()}")
        canShowHint = input.layout?.getEllipsisCount(0) == 0
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        launcher.deviceProfile.inv.addOnChangeListener(this)
        launcher.addOnDeviceProfileChangeListener(this)
        setupPadding()
        if (::appsView.isInitialized) {
            appsView.appsStore?.addUpdateListener(this)
        }
        input.viewTreeObserver.addOnGlobalLayoutListener(this)
    }

    override fun onDetachedFromWindow() {
        input.removeCallbacks(showKeyboardRunnable)
        paddingAnimator?.cancel()
        paddingAnimator = null
        launcher.deviceProfile.inv.removeOnChangeListener(this)
        launcher.removeOnDeviceProfileChangeListener(this)
        if (::appsView.isInitialized) {
            appsView.appsStore?.removeUpdateListener(this)
        }
        input.viewTreeObserver.removeOnGlobalLayoutListener(this)
        setDirectFocus(false)
        super.onDetachedFromWindow()
    }

    override fun onAppsUpdated() {
        app.lawnchair.search.PrimeSearchTrace.record("drawer appsUpdated")
        searchBarController.refreshSearchResult()
    }

    override fun initializeSearch(appsView: ActivityAllAppsContainerView<*>) {
        apps = appsView.searchResultList as LawnchairAlphabeticalAppsList<*>
        this.appsView = appsView
        // Use the drawer pipeline so results are grouped into autonomous
        // category cards. Prime Search remains a read-only reference, and
        // all search preferences stay scoped to the drawer.
        val algorithm = app.lawnchair.search.algorithms.LawnchairLocalSearchAlgorithm(
            context,
            primeSearch = false,
            primeMatching = true,
            preferenceSurface = app.lawnchair.prime.search.PrimeSearchResultPreferences.Surface.DRAWER,
        )
        this.searchAlgorithm = algorithm
        searchBarController.initialize(
            algorithm,
            input,
            launcher,
            this,
        )
        input.initialize(appsView)
    }

    override fun resetSearch() {
        input.removeCallbacks(showKeyboardRunnable)
        if (inCategorySearch) {
            categoryBackHandler?.invoke()
            return
        }
        searchBarController.reset()
    }

    override fun setDirectFocus(directFocus: Boolean) {
        isDirectFocus = directFocus
    }

    // Let the editor acquire focus before asking the IME to bind to it. Coalesce
    // repeated taps and do not reopen the keyboard on a detached or reset field.
    private fun postShowKeyboard() {
        input.removeCallbacks(showKeyboardRunnable)
        input.post(showKeyboardRunnable)
    }

    override fun preDispatchKeyEvent(event: KeyEvent) {
        // Determine if the key event was actual text, if so, focus the search bar and then dispatch
        // the key normally so that it can process this key event
        if (!searchBarController.isSearchFieldFocused && event.action == KeyEvent.ACTION_DOWN) {
            val unicodeChar = event.unicodeChar
            val isKeyNotWhitespace = unicodeChar > 0 &&
                !Character.isWhitespace(unicodeChar) &&
                !Character.isSpaceChar(unicodeChar)
            if (isKeyNotWhitespace) {
                val gotKey = TextKeyListener.getInstance().onKeyDown(input, searchQueryBuilder, event.keyCode, event)
                if (gotKey && searchQueryBuilder.isNotEmpty()) {
                    if (input.requestFocus()) postShowKeyboard()
                }
            }
        }
    }

    private fun updateDrawerTabsSearchVisibility(active: Boolean) {
        if (!::appsView.isInitialized) return
        fun findTabs(view: View): app.lawnchair.prime.drawer.PrimeDrawerTabsView? {
            if (view is app.lawnchair.prime.drawer.PrimeDrawerTabsView) return view
            if (view is ViewGroup) for (index in 0 until view.childCount) {
                findTabs(view.getChildAt(index))?.let { return it }
            }
            return null
        }
        findTabs(appsView)?.setDrawerSearchActive(active)
    }

    override fun onSearchResult(query: String, items: ArrayList<AdapterItem>?) {
        app.lawnchair.search.PrimeSearchTrace.record("drawer onSearchResult len=${query.length} items=${items?.size ?: 0}")
        if (inCategorySearch) {
            detailCallback?.invoke(query, items)
            return
        }
        if (items != null) {
            updateDrawerTabsSearchVisibility(true)
            apps.setSearchResults(items)
            notifyResultChanged()
            appsView.setSearchResults(items)
        }
    }

    override fun clearSearchResult() {
        updateDrawerTabsSearchVisibility(false)
        app.lawnchair.search.PrimeSearchTrace.record("drawer clearSearchResult")
        if (inCategorySearch) {
            detailCallback?.invoke("", null)
            return
        }
        if (apps.setSearchResults(null)) {
            notifyResultChanged()
        }

        // Clear the search query
        searchQueryBuilder.clear()
        searchQueryBuilder.clearSpans()
        Selection.setSelection(searchQueryBuilder, 0)
        appsView.onClearSearchResult()
        appsView.floatingHeaderView?.setFloatingRowsCollapsed(false)
    }

    private fun notifyResultChanged() {
        appsView.mSearchRecyclerView.onSearchResultsChanged()
    }

    override fun setInsets(insets: Rect) {
        (layoutParams as MarginLayoutParams).apply {
            topMargin = when {
                hideSearchBar -> 0

                // Sheet mode already pads the container with status-bar insets; only clear the
                // drag handle. Re-applying insets.top here created the large empty band under it.
                launcher.deviceProfile.shouldShowAllAppsOnSheet() ->
                    resources.getDimensionPixelSize(R.dimen.bottom_sheet_handle_area_height)

                else -> max(-allAppsSearchVerticalOffset, insets.top - qsbMarginTopAdjusting)
            }
        }
        requestLayout()
    }

    override fun getEditText() = input

    override fun setBackgroundVisibility(visible: Boolean, maxAlpha: Float) {
        if (bgVisible != visible) {
            bgVisible = visible
            bgAlpha = maxAlpha
            if (visible) {
                bgAlphaAnimator.start()
            } else {
                bgAlphaAnimator.reverse()
            }
        } else if (bgAlpha != maxAlpha && !bgAlphaAnimator.isRunning && visible) {
            bgAlpha = maxAlpha
            bgAlphaAnimator.setCurrentFraction(maxAlpha)
            updateBgAlpha()
        }
    }

    override fun getBackgroundVisibility(): Boolean {
        return bgVisible
    }

    private fun updateBgAlpha() {
        val fraction = bgAlphaAnimator.animatedFraction
        bgAlphaState = Utilities.mapRange(fraction, 0f, bgAlpha)
    }

    override fun onDeviceProfileChanged(dp: DeviceProfile) {
        setupPadding(dp)
        requestLayout()
    }

    override fun onIdpChanged(modelPropertiesChanged: Boolean) {
        setupPadding()
        invalidate()
        requestLayout()
    }
}
