package app.lawnchair.prime.drawer;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.content.DialogInterface;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.EditText;
import android.widget.CheckBox;
import android.widget.ScrollView;
import android.util.TypedValue;

import androidx.annotation.Nullable;
import android.app.AlertDialog;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;

import com.android.launcher3.R;
import com.android.launcher3.Utilities;
import com.android.launcher3.AbstractFloatingView;
import com.android.launcher3.allapps.FloatingHeaderRow;
import com.android.launcher3.allapps.FloatingHeaderView;
import com.android.launcher3.allapps.ActivityAllAppsContainerView;
import com.android.launcher3.model.data.AppInfo;
import com.android.launcher3.util.Themes;
import com.android.launcher3.views.ActivityContext;
import com.android.launcher3.views.OptionsPopupView;
import com.android.launcher3.logging.StatsLogManager.LauncherEvent;

import java.util.List;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;

import app.lawnchair.blur.GlassSurface;
import app.lawnchair.theme.blur.BlurTokens;
import app.lawnchair.preferences.PreferenceManager;
import app.lawnchair.preferences2.PreferenceManager2;
import app.lawnchair.ui.preferences.PreferenceActivity;
import app.lawnchair.ui.preferences.navigation.PrimeDrawerCategory;
import app.lawnchair.ui.preferences.navigation.PrimeDrawerCategoryFolders;
import app.lawnchair.ui.preferences.navigation.PrimeDrawerCategoryAdvanced;
import app.lawnchair.ui.preferences.navigation.PrimeDrawerCategories;
import app.lawnchair.ui.preferences.navigation.AppDrawer;

/** Prime's independent horizontal drawer tab row. */
public class PrimeDrawerTabsView extends HorizontalScrollView implements FloatingHeaderRow, SharedPreferences.OnSharedPreferenceChangeListener {

    private final PreferenceManager mPrefs;
    private final PrimeDrawerTabsRepository mRepository;
    private final LinearLayout mTabsContainer;
    private boolean mIsScrolledOut;
    private boolean mDrawerSearchActive;
    private boolean mRestoreSelectedTabAfterLayout;
    private OptionsPopupView<?> mTabPopup;
    private String mDraggingTabId;
    private float mLongPressDownX;
    private float mLastTouchRawX;
    private float mLastTouchRawY;
    private View mGesturePill;
    private String mGestureTabId;
    private boolean mLongPressActive;
    private final int mTouchSlop;
    private FloatingHeaderView mHeaderParent;
    private boolean mSwipeCommitInProgress;
    private boolean mDirectSelectionInProgress;
    private String mSwipePreviewTabId;
    private boolean mSwipePreviewPillSelected;
    private int mSwipeTabsStartScrollX;
    private int mSwipeTabsTargetScrollX;
    private float mRowDownX;
    private float mRowDownY;
    private boolean mRowHorizontalScroll;
    private final app.lawnchair.theme.ThemeColorInvalidation.Listener mThemeColorListener =
            this::refreshPrimeThemeColors;

    public PrimeDrawerTabsView(Context context) {
        this(context, null);
    }

    public PrimeDrawerTabsView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        mPrefs = PreferenceManager.getInstance(context);
        mRepository = new PrimeDrawerTabsRepository(context);
        mTouchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        mTabsContainer = new LinearLayout(context);
        mTabsContainer.setOrientation(LinearLayout.HORIZONTAL);
        mTabsContainer.setGravity(Gravity.CENTER_VERTICAL);
        addView(mTabsContainer, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        setHorizontalScrollBarEnabled(false);
        setOnTouchListener((v, event) -> handleRowTouch(event));
    }

    @Override
    public void setup(FloatingHeaderView parent, FloatingHeaderRow[] rows, boolean tabsHidden) {
        mHeaderParent = parent;
        refresh(parent);
        if (parent.getParent() instanceof ActivityAllAppsContainerView) {
            ((ActivityAllAppsContainerView<?>) parent.getParent())
                    .setPrimeDrawerSwipeListener(
                            () -> mPrefs.getDrawerTabsEnabled().get()
                                    && mPrefs.getDrawerTabsSwipeEnabled().get(),
                            swipeLeft -> {
                                String targetTabId = getSwipeTargetTabId(swipeLeft);
                                setSwipePreviewTab(targetTabId);
                                return targetTabId;
                            },
                            progress -> updateSwipeTabsScroll(progress),
                            swipeLeft -> commitSwipeTab(parent, swipeLeft),
                            committed -> clearSwipePreview(committed));
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mRepository.registerConfigurationChangeListener(this);
        app.lawnchair.theme.ThemeColorInvalidation.INSTANCE.addListener(mThemeColorListener);
    }

    @Override
    protected void onDetachedFromWindow() {
        mRepository.unregisterConfigurationChangeListener(this);
        app.lawnchair.theme.ThemeColorInvalidation.INSTANCE.removeListener(mThemeColorListener);
        super.onDetachedFromWindow();
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
        if ((!PrimeDrawerTabsRepository.PREF_CONFIGURATION.equals(key)
                && !PrimeDrawerTabsRepository.PREF_SELECTED_TAB.equals(key))
                || mHeaderParent == null) return;
        Runnable update = () -> {
            if (mHeaderParent == null) return;
            if (mSwipeCommitInProgress
                    && PrimeDrawerTabsRepository.PREF_SELECTED_TAB.equals(key)) {
                // The persistent destination page is already live. A swipe selection change must
                // update only the pill state; rebuilding app content here recreates the handoff.
                mSwipeCommitInProgress = false;
                updateSwipePillSelection(mRepository.getConfiguration().getSelectedTabId());
                return;
            }
            if (PrimeDrawerTabsRepository.PREF_SELECTED_TAB.equals(key)) {
                // Direct tab clicks refresh synchronously in selectTab(). Do not run a second
                // asynchronous refresh for the same selection change.
                return;
            }
            refresh(mHeaderParent);
            mHeaderParent.onPrimeDrawerTabSelected();
        };
        // Configuration changes made in the settings screen should refresh the
        // active category in the same UI turn, not wait for a queued redraw.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            update.run();
        } else {
            post(update);
        }
    }

    private void refresh(FloatingHeaderView parent) {
        refreshForConfiguration(parent, mRepository.getConfiguration());
    }

    /** Re-resolves every theme-backed pill color without rebuilding the launcher. */
    public void refreshPrimeThemeColors() {
        if (mHeaderParent != null) {
            refresh(mHeaderParent);
            invalidate();
        }
    }

    /** Hide category navigation while drawer search results are displayed. */
    public void setDrawerSearchActive(boolean active) {
        if (mDrawerSearchActive == active) return;
        mDrawerSearchActive = active;
        setVisibility(active ? GONE : (mPrefs.getDrawerTabsEnabled().get() ? VISIBLE : GONE));
    }

    private void refreshForConfiguration(
            FloatingHeaderView parent, PrimeDrawerTabsConfiguration configuration) {
        boolean enabled = mPrefs.getDrawerTabsEnabled().get();
        setVisibility(mDrawerSearchActive ? GONE : enabled && !mIsScrolledOut ? VISIBLE : enabled ? INVISIBLE : GONE);
        mTabsContainer.removeAllViews();
        mRestoreSelectedTabAfterLayout = enabled;
        if (!enabled) {
            if (parent.getParent() instanceof ActivityAllAppsContainerView) {
                ((ActivityAllAppsContainerView<?>) parent.getParent())
                        .setPrimeSequenceWarmTabs(java.util.Collections.emptyList());
            }
            return;
        }
        updateStickyBackground(configuration);
        List<PrimeDrawerTab> tabs = configuration.getTabs();
        boolean hasUserTabs = false;
        for (PrimeDrawerTab candidate : tabs) {
            if (!candidate.isSystem()) {
                hasUserTabs = true;
                break;
            }
        }
        for (PrimeDrawerTab tab : tabs) {
            if (!isTabVisible(tab, hasUserTabs)) continue;
            String label;
            if (PrimeDrawerTabsRepository.ALL_TAB_ID.equals(tab.getId())) {
                label = getContext().getString(R.string.prime_tab_all);
            } else if (PrimeDrawerTabsRepository.UNCLASSIFIED_TAB_ID.equals(tab.getId())) {
                label = getContext().getString(R.string.prime_tab_unclassified);
            } else {
                label = tab.getTitle();
            }
            final String tabId = tab.getId();
            Integer tabColor = tab.getVisualOverrides().getTabColor();
            TextView pill = addPill(label, tabId.equals(configuration.getSelectedTabId()), tabColor, tabId, false, () ->
                    selectTab(parent, tabId, getDirectTabDirection(tabId)));
            pill.setTag(tabId);
            pill.setOnTouchListener((v, event) -> {
                mLastTouchRawX = event.getRawX();
                mLastTouchRawY = event.getRawY();
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    mLongPressDownX = event.getRawX();
                    mLongPressActive = false;
                } else if (event.getActionMasked() == MotionEvent.ACTION_MOVE
                        && mLongPressActive
                        && Math.abs(event.getRawX() - mLongPressDownX) > mTouchSlop) {
                    if (mTabPopup != null) {
                        mTabPopup.close(false);
                        mTabPopup = null;
                    }
                    mLongPressActive = false;
                    mDraggingTabId = tabId;
                    mGesturePill = v;
                    mGestureTabId = tabId;
                    reorderDraggedTab(event.getRawX());
                    return true;
                } else if (event.getActionMasked() == MotionEvent.ACTION_UP
                        || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    mLongPressActive = false;
                }
                return false;
            });
            pill.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                mLongPressActive = true;
                mLongPressDownX = mLastTouchRawX;
                mGesturePill = v;
                mGestureTabId = tabId;
                showTabMenu(parent, tab, pill);
                return true;
            });
        }
        if (getContext().getSharedPreferences("prime_drawer_tab_ui", Context.MODE_PRIVATE)
                .getBoolean("show_add_category_tab", true)) {
            addPill("+", false, null, null, true, () -> showCreateTabDialog(parent));
        }
        if (parent.getParent() instanceof ActivityAllAppsContainerView) {
            List<String> warmIds = new ArrayList<>();
            if ("continuous".equals(mPrefs.getDrawerTabsSelectionTransition().get())) {
                for (PrimeDrawerTab tab : tabs) {
                    if (isTabVisible(tab, hasUserTabs)) warmIds.add(tab.getId());
                }
            }
            ((ActivityAllAppsContainerView<?>) parent.getParent()).setPrimeSequenceWarmTabs(warmIds);
        }
        // The freshly rebuilt pills have no final bounds yet. Restore the selected tab
        // only after HorizontalScrollView has measured and laid out the new row.
        requestLayout();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (!mRestoreSelectedTabAfterLayout || mDrawerSearchActive || getWidth() == 0) return;
        String selectedId = mRepository.getConfiguration().getSelectedTabId();
        View selected = mTabsContainer.findViewWithTag(selectedId);
        if (selected == null) {
            mRestoreSelectedTabAfterLayout = false;
            return;
        }
        if (selected.getWidth() == 0) return;
        mRestoreSelectedTabAfterLayout = false;
        scrollTo(getCenteredScrollX(selectedId), 0);
    }

    private void updateStickyBackground(PrimeDrawerTabsConfiguration configuration) {
        // The tab row must not paint another drawer background layer. Keeping it transparent
        // lets the active drawer background show through without darkening or covering items.
        setBackgroundColor(android.graphics.Color.TRANSPARENT);
    }

    private void setSwipePreviewTab(String tabId) {
        if (tabId == null || tabId.equals(mSwipePreviewTabId)) return;
        mSwipePreviewTabId = tabId;
        mSwipePreviewPillSelected = false;
        // Keep A visually selected while the destination is only a preview. The pill switches
        // to B only after the page transition crosses its midpoint.
        updateSwipePillSelection(mRepository.getConfiguration().getSelectedTabId());
        mSwipeTabsStartScrollX = getScrollX();
        mSwipeTabsTargetScrollX = getCenteredScrollX(tabId);
    }

    private int getCenteredScrollX(String tabId) {
        View selected = mTabsContainer.findViewWithTag(tabId);
        if (selected == null || getWidth() == 0) return getScrollX();

        int maxScroll = Math.max(0,
                mTabsContainer.getWidth() + getPaddingLeft() + getPaddingRight() - getWidth());

        // For the rightmost category, reveal the end of the row instead of centering the pill.
        // The trailing "+" action must remain visible next to the selected last category.
        boolean isLastTab = true;
        for (int i = mTabsContainer.indexOfChild(selected) + 1;
                i < mTabsContainer.getChildCount(); i++) {
            if (mTabsContainer.getChildAt(i).getTag() instanceof String) {
                isLastTab = false;
                break;
            }
        }
        if (isLastTab) return maxScroll;

        int viewportWidth = getWidth() - getPaddingLeft() - getPaddingRight();
        int selectedCenter = selected.getLeft() + selected.getWidth() / 2;
        int desiredScroll = selectedCenter - viewportWidth / 2 - getPaddingLeft();
        return Math.max(0, Math.min(desiredScroll, maxScroll));
    }

    private void updateSwipeTabsScroll(float progress) {
        if (mSwipePreviewTabId == null) return;
        int scrollX = Math.round(mSwipeTabsStartScrollX
                + (mSwipeTabsTargetScrollX - mSwipeTabsStartScrollX) * progress);
        scrollTo(scrollX, 0);

        boolean selectPreview = progress >= 0.5f;
        if (selectPreview != mSwipePreviewPillSelected) {
            mSwipePreviewPillSelected = selectPreview;
            updateSwipePillSelection(selectPreview
                    ? mSwipePreviewTabId
                    : mRepository.getConfiguration().getSelectedTabId());
        }
    }

    private void clearSwipePreview(boolean committed) {
        String selectedTabId = mRepository.getConfiguration().getSelectedTabId();
        mSwipePreviewTabId = null;
        mSwipePreviewPillSelected = false;
        updateSwipePillSelection(selectedTabId);
        if (committed && !mDirectSelectionInProgress) ensureSelectedTabVisible(selectedTabId);
    }

    private void updateSwipePillSelection(String tabId) {
        PrimeDrawerTabsConfiguration configuration = mRepository.getConfiguration();

        // Never rebuild the tab row for a transient swipe preview. Recreating every pill here can
        // detach the view that is currently receiving a normal tap, making ACTION_UP/click appear
        // unreliable after the swipe experiment was enabled.
        for (int i = 0; i < mTabsContainer.getChildCount(); i++) {
            View child = mTabsContainer.getChildAt(i);
            Object tag = child.getTag();
            if (!(child instanceof TextView) || !(tag instanceof String)) continue;

            String childTabId = (String) tag;
            PrimeDrawerTab childTab = null;
            for (PrimeDrawerTab candidate : configuration.getTabs()) {
                if (childTabId.equals(candidate.getId())) {
                    childTab = candidate;
                    break;
                }
            }
            if (childTab == null) continue;
            applyPillSelectionStyle(
                    (TextView) child,
                    childTabId.equals(tabId),
                    childTab.getVisualOverrides().getTabColor(), childTabId);
        }
    }

    private void recordActiveTabColorSource(@Nullable Integer categoryColor,
            @Nullable Integer modeColor, int resolvedColor) {
        if (mHeaderParent == null
                || !(mHeaderParent.getParent() instanceof ActivityAllAppsContainerView)) return;
        PreferenceManager2 prefs2 = PreferenceManager2.getInstance(getContext());
        app.lawnchair.theme.color.ColorOption drawerOption = prefs2.getDrawerTabsColorBlocking();
        app.lawnchair.theme.color.ColorOption masterOption = prefs2.getTabsColorBlocking();
        String source = categoryColor != null
                ? "category" : modeColor != null ? "mode" : "master/theme";
        ((ActivityAllAppsContainerView<?>) mHeaderParent.getParent()).recordPrimeSwipeDebugEvent(
                "TAB_COLOR source=" + source
                        + " category=" + categoryColor
                        + " mode=" + modeColor
                        + " drawer=" + drawerOption
                        + " master=" + masterOption
                        + " resolved=" + String.format("#%08X", resolvedColor));
    }

    /** Tint over the drawer's already blurred background, not a second blur surface. */
    private static final class PillBackground extends GradientDrawable {
        private final int originalColor;

        PillBackground(int color, float radius) {
            originalColor = color;
            setShape(GradientDrawable.RECTANGLE);
            setCornerRadius(radius);
        }

        void refreshGlass(Context context) {
            int color = BlurTokens.glassLayerColor(context, GlassSurface.DRAWER, originalColor);
            if (getColor() == null || getColor().getDefaultColor() != color) {
                setColor(color);
            }
        }
    }

    /** Update existing pills without interrupting taps, dragging or animated tab selection. */
    public void refreshGlassLayers() {
        for (int i = 0; i < mTabsContainer.getChildCount(); i++) {
            if (mTabsContainer.getChildAt(i).getBackground() instanceof PillBackground) {
                ((PillBackground) mTabsContainer.getChildAt(i).getBackground())
                        .refreshGlass(getContext());
            }
        }
    }

    private static class PillStyle {
        final PillBackground background;
        final int textColor;

        PillStyle(PillBackground background, int textColor) {
            this.background = background;
            this.textColor = textColor;
        }

        void apply(TextView pill) {
            background.refreshGlass(pill.getContext());
            pill.setTextColor(textColor);
            pill.setBackground(background);
        }
    }

    private PillStyle createPillStyle(boolean selected, @Nullable Integer selectedColor,
            String tabId, boolean recordDebug) {
        int color;
        if (selected) {
            Integer modeTabColor = resolveModeTabColor();
            color = selectedColor != null
                    ? selectedColor
                    : modeTabColor != null ? modeTabColor : resolveDefaultTabColor();
            if (recordDebug) recordActiveTabColorSource(selectedColor, modeTabColor, color);
        } else {
            color = resolveInactiveTabColor();
        }
        return new PillStyle(new PillBackground(color, dp(16)),
                resolveTabTextColor(color, selected, tabId));
    }

    private void applyPillSelectionStyle(
            TextView pill, boolean selected, @Nullable Integer selectedColor, String tabId) {
        createPillStyle(selected, selectedColor, tabId, true).apply(pill);
    }

    private void commitSwipeTab(FloatingHeaderView parent, boolean swipeLeft) {
        String targetTabId = getSwipeTargetTabId(swipeLeft);
        if (targetTabId == null) return;
        PrimeDrawerTabsConfiguration configuration = mRepository.getConfiguration();
        if (targetTabId.equals(configuration.getSelectedTabId())) return;

        // The arrived RecyclerView is promoted to the active Prime page by the container.
        // Persist only the selection here: rebuilding the old live RecyclerView would recreate
        // the preview->live handoff that persistent pages are specifically meant to remove.
        mSwipeCommitInProgress = true;
        mRepository.setSelectedTab(targetTabId);
    }

    private int getDirectTabDirection(String targetTabId) {
        PrimeDrawerTabsConfiguration configuration = mRepository.getConfiguration();
        boolean hasUserTabs = false;
        for (PrimeDrawerTab tab : configuration.getTabs()) {
            if (!tab.isSystem()) {
                hasUserTabs = true;
                break;
            }
        }

        int currentIndex = -1;
        int targetIndex = -1;
        int visibleIndex = 0;
        for (PrimeDrawerTab tab : configuration.getTabs()) {
            if (!isTabVisible(tab, hasUserTabs)) continue;
            if (tab.getId().equals(configuration.getSelectedTabId())) {
                currentIndex = visibleIndex;
            }
            if (tab.getId().equals(targetTabId)) {
                targetIndex = visibleIndex;
            }
            visibleIndex++;
        }
        if (currentIndex < 0 || targetIndex < 0 || currentIndex == targetIndex) return 0;
        return targetIndex > currentIndex ? 1 : -1;
    }

    private List<String> getSelectionPath(PrimeDrawerTabsConfiguration configuration,
            String targetId) {
        List<String> path = new ArrayList<>();
        if ("continuous".equals(mPrefs.getDrawerTabsSelectionTransition().get())) {
            boolean hasUserTabs = false;
            for (PrimeDrawerTab tab : configuration.getTabs()) {
                if (!tab.isSystem()) {
                    hasUserTabs = true;
                    break;
                }
            }
            List<String> visibleIds = new ArrayList<>();
            for (PrimeDrawerTab tab : configuration.getTabs()) {
                if (isTabVisible(tab, hasUserTabs)) visibleIds.add(tab.getId());
            }
            int from = visibleIds.indexOf(configuration.getSelectedTabId());
            int to = visibleIds.indexOf(targetId);
            if (from >= 0 && to >= 0 && from != to) {
                int step = to > from ? 1 : -1;
                for (int i = from + step; ; i += step) {
                    path.add(visibleIds.get(i));
                    if (i == to) break;
                }
            }
        }
        if (path.isEmpty()) path.add(targetId);
        return path;
    }

    private void selectTab(FloatingHeaderView parent, String tabId, int direction) {
        // Do not let a second tap force an immediate rebind halfway through a transition.
        if (mDirectSelectionInProgress) return;
        PrimeDrawerTabsConfiguration configuration = mRepository.getConfiguration();
        if (tabId.equals(configuration.getSelectedTabId())) {
            ensureSelectedTabVisible(tabId);
            return;
        }
        if (parent.getParent() instanceof ActivityAllAppsContainerView) {
            ActivityAllAppsContainerView<?> container =
                    (ActivityAllAppsContainerView<?>) parent.getParent();
            if (container.isPrimeTabTransitionInProgress()) return;
            List<String> path = getSelectionPath(configuration, tabId);
            mDirectSelectionInProgress = true;
            animateSelection(parent, container, path, direction);
            return;
        }
        selectTabImmediately(parent, tabId, direction);
    }

    private void animateSelection(FloatingHeaderView parent,
            ActivityAllAppsContainerView<?> container, List<String> path, int direction) {
        String finalTabId = path.get(path.size() - 1);
        Runnable finish = () -> {
            mDirectSelectionInProgress = false;
            if (!finalTabId.equals(mRepository.getConfiguration().getSelectedTabId())) {
                if (isAttachedToWindow()) selectTabImmediately(parent, finalTabId, direction);
                else mRepository.setSelectedTab(finalTabId);
            } else {
                ensureSelectedTabVisible(finalTabId);
            }
        };
        if (!isAttachedToWindow() || !container.isInAllApps()) {
            finish.run();
            return;
        }

        boolean started;
        if (path.size() > 1) {
            PrimeDrawerTabsConfiguration configuration = mRepository.getConfiguration();
            String initialTab = configuration.getSelectedTabId();
            int[] scrollPositions = new int[path.size() + 1];
            TextView[] pills = new TextView[path.size() + 1];
            PillStyle[] activeStyles = new PillStyle[pills.length];
            PillStyle[] inactiveStyles = new PillStyle[pills.length];
            scrollPositions[0] = getScrollX();
            // Resolve theme colors and drawables up front. Motion must not re-read the
            // theme or restyle every pill whenever it passes a category boundary.
            for (int i = 0; i < pills.length; i++) {
                String id = i == 0 ? initialTab : path.get(i - 1);
                if (i > 0) scrollPositions[i] = getCenteredScrollX(id);
                View view = mTabsContainer.findViewWithTag(id);
                if (!(view instanceof TextView)) continue;
                pills[i] = (TextView) view;
                Integer color = null;
                for (PrimeDrawerTab tab : configuration.getTabs()) {
                    if (id.equals(tab.getId())) {
                        color = tab.getVisualOverrides().getTabColor();
                        break;
                    }
                }
                activeStyles[i] = createPillStyle(true, color, id, false);
                inactiveStyles[i] = createPillStyle(false, color, id, false);
            }
            int[] lastPill = {0};
            started = container.animatePrimeTabSequence(path, direction > 0, position -> {
                int from = Math.min(path.size() - 1, (int) (float) position);
                float fraction = position - from;
                scrollTo(Math.round(scrollPositions[from] +
                        (scrollPositions[from + 1] - scrollPositions[from]) * fraction), 0);
                int nearest = Math.min(path.size(), Math.round(position));
                if (nearest != lastPill[0]) {
                    int previous = lastPill[0];
                    if (pills[previous] != null) inactiveStyles[previous].apply(pills[previous]);
                    if (pills[nearest] != null) activeStyles[nearest].apply(pills[nearest]);
                    lastPill[0] = nearest;
                }
            }, () -> commitAnimatedTab(finalTabId), () -> {
                // In the exceptional case where a complete strip could not be rendered,
                // preserve an animated handoff rather than snapping straight to the target.
                if (!finalTabId.equals(mRepository.getConfiguration().getSelectedTabId())
                        && isAttachedToWindow() && container.isInAllApps()
                        && !container.isSearching()) {
                    setSwipePreviewTab(finalTabId);
                    if (container.animatePrimeTabSelection(finalTabId, direction > 0,
                            220L, null, () -> commitAnimatedTab(finalTabId), finish)) {
                        return;
                    }
                }
                finish.run();
            });
        } else {
            setSwipePreviewTab(finalTabId);
            started = container.animatePrimeTabSelection(finalTabId, direction > 0,
                    220L, null, () -> commitAnimatedTab(finalTabId), finish);
        }
        if (!started) finish.run();
    }

    private void commitAnimatedTab(String tabId) {
        // Persist only after the actual destination has arrived. The preference listener
        // updates the pill without rebuilding the promoted page.
        mSwipeCommitInProgress = true;
        mRepository.setSelectedTab(tabId);
    }

    private void selectTabImmediately(FloatingHeaderView parent, String tabId, int direction) {
        // Fallback when the drawer or destination has not been laid out yet.
        clearSwipePreview(false);
        mRepository.setSelectedTab(tabId);
        refresh(parent);
        parent.onPrimeDrawerTabSelected(direction);
    }

    private void ensureSelectedTabVisible(String tabId) {
        post(() -> {
            // A subsequent configuration update or tab selection may already have superseded
            // this queued request. Do not recenter on an obsolete selection.
            if (!tabId.equals(mRepository.getConfiguration().getSelectedTabId())) return;
            View selected = mTabsContainer.findViewWithTag(tabId);
            if (selected == null) return;
            if (mRestoreSelectedTabAfterLayout || isLayoutRequested()
                    || mTabsContainer.isLayoutRequested() || selected.getWidth() == 0
                    || getWidth() == 0 || mDrawerSearchActive) {
                mRestoreSelectedTabAfterLayout = true;
                requestLayout();
                return;
            }
            int desiredScroll = getCenteredScrollX(tabId);
            if (desiredScroll != getScrollX()) smoothScrollTo(desiredScroll, 0);
        });
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        mLastTouchRawX = event.getRawX();
        mLastTouchRawY = event.getRawY();
        if (mLongPressActive && mGesturePill != null && mGestureTabId != null
                && event.getActionMasked() == MotionEvent.ACTION_MOVE
                && Math.abs(event.getRawX() - mLongPressDownX) > mTouchSlop) {
            if (mTabPopup != null) {
                mTabPopup.close(false);
                mTabPopup = null;
            }
            mLongPressActive = false;
            mDraggingTabId = mGestureTabId;
            getParent().requestDisallowInterceptTouchEvent(true);
            reorderDraggedTab(event.getRawX());
            return true;
        }
        if (mDraggingTabId != null) {
            if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                reorderDraggedTab(event.getRawX());
                return true;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_UP
                    || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                persistCurrentOrder();
                mDraggingTabId = null;
                mGesturePill = null;
                mGestureTabId = null;
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    public void onDrawerOpening() {
        if (!mPrefs.getDrawerTabsEnabled().get()) return;
        PrimeDrawerTabsConfiguration configuration = mRepository.getConfiguration();
        String openMode = mPrefs.getDrawerTabsOpenMode().get();
        String targetTabId = configuration.getSelectedTabId();
        boolean hasUserTabs = false;
        for (PrimeDrawerTab tab : configuration.getTabs()) {
            if (!tab.isSystem()) {
                hasUserTabs = true;
                break;
            }
        }
        List<PrimeDrawerTab> visibleTabs = new ArrayList<>();
        for (PrimeDrawerTab tab : configuration.getTabs()) {
            if (isTabVisible(tab, hasUserTabs)) visibleTabs.add(tab);
        }
        if (visibleTabs.isEmpty()) return;
        if ("first".equals(openMode)) {
            targetTabId = visibleTabs.get(0).getId();
        } else if ("default".equals(openMode)) {
            targetTabId = configuration.getDefaultTabId();
        }
        boolean targetVisible = false;
        for (PrimeDrawerTab tab : visibleTabs) {
            if (tab.getId().equals(targetTabId)) {
                targetVisible = true;
                break;
            }
        }
        if (!targetVisible) targetTabId = visibleTabs.get(0).getId();
        if (!targetTabId.equals(configuration.getSelectedTabId())) {
            mRepository.setSelectedTab(targetTabId);
        }
        if (getParent() instanceof FloatingHeaderView) {
            FloatingHeaderView parent = (FloatingHeaderView) getParent();
            refresh(parent);
            parent.onPrimeDrawerTabSelected();
        }
    }

    private String getSwipeTargetTabId(boolean swipeLeft) {
        if (!mPrefs.getDrawerTabsEnabled().get() || !mPrefs.getDrawerTabsSwipeEnabled().get()) {
            return null;
        }

        PrimeDrawerTabsConfiguration configuration = mRepository.getConfiguration();
        boolean hasUserTabs = false;
        for (PrimeDrawerTab tab : configuration.getTabs()) {
            if (!tab.isSystem()) {
                hasUserTabs = true;
                break;
            }
        }

        List<PrimeDrawerTab> visibleTabs = new ArrayList<>();
        for (PrimeDrawerTab tab : configuration.getTabs()) {
            if (isTabVisible(tab, hasUserTabs)) visibleTabs.add(tab);
        }
        if (visibleTabs.size() < 2) return null;

        int currentIndex = 0;
        for (int i = 0; i < visibleTabs.size(); i++) {
            if (visibleTabs.get(i).getId().equals(configuration.getSelectedTabId())) {
                currentIndex = i;
                break;
            }
        }

        int targetIndex = swipeLeft ? currentIndex + 1 : currentIndex - 1;
        if (targetIndex < 0 || targetIndex >= visibleTabs.size()) return null;
        return visibleTabs.get(targetIndex).getId();
    }

    private boolean switchTabBySwipe(FloatingHeaderView parent, boolean swipeLeft) {
        if (!mPrefs.getDrawerTabsEnabled().get() || !mPrefs.getDrawerTabsSwipeEnabled().get()) return false;

        PrimeDrawerTabsConfiguration configuration = mRepository.getConfiguration();
        boolean hasUserTabs = false;
        for (PrimeDrawerTab tab : configuration.getTabs()) {
            if (!tab.isSystem()) {
                hasUserTabs = true;
                break;
            }
        }

        List<PrimeDrawerTab> visibleTabs = new ArrayList<>();
        for (PrimeDrawerTab tab : configuration.getTabs()) {
            if (isTabVisible(tab, hasUserTabs)) visibleTabs.add(tab);
        }
        if (visibleTabs.size() < 2) return false;

        int currentIndex = 0;
        for (int i = 0; i < visibleTabs.size(); i++) {
            if (visibleTabs.get(i).getId().equals(configuration.getSelectedTabId())) {
                currentIndex = i;
                break;
            }
        }

        int targetIndex = swipeLeft ? currentIndex + 1 : currentIndex - 1;
        if (targetIndex < 0 || targetIndex >= visibleTabs.size()) return false;

        selectTab(parent, visibleTabs.get(targetIndex).getId(), swipeLeft ? 1 : -1);
        return true;
    }

    private boolean isTabVisible(PrimeDrawerTab tab, boolean hasUserTabs) {
        if (PrimeDrawerTabsRepository.ALL_TAB_ID.equals(tab.getId())) {
            return !mPrefs.getDrawerTabsHideAll().get()
                    || (!hasUserTabs && mPrefs.getDrawerTabsHideUnclassified().get());
        }
        if (PrimeDrawerTabsRepository.UNCLASSIFIED_TAB_ID.equals(tab.getId())) {
            return !mPrefs.getDrawerTabsHideUnclassified().get();
        }
        return true;
    }

    private boolean handleRowTouch(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mRowDownX = event.getRawX();
                mRowDownY = event.getRawY();
                mRowHorizontalScroll = false;
                // This row owns horizontal navigation of the category strip. Claim the touch
                // sequence immediately so the surrounding drawer cannot reinterpret the same
                // drag as a page swipe before HorizontalScrollView crosses its own touch slop.
                getParent().requestDisallowInterceptTouchEvent(true);
                return false;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getRawX() - mRowDownX;
                float dy = event.getRawY() - mRowDownY;
                if (!mRowHorizontalScroll
                        && Math.abs(dx) > mTouchSlop
                        && Math.abs(dx) > Math.abs(dy)) {
                    mRowHorizontalScroll = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                return false;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                getParent().requestDisallowInterceptTouchEvent(false);
                mRowHorizontalScroll = false;
                return false;
            default:
                return false;
        }
    }

    private void reorderDraggedTab(float rawX) {
        View dragged = mGesturePill;
        if (dragged == null) return;

        int from = mTabsContainer.indexOfChild(dragged);
        if (from < 0) return;

        int[] containerLocation = new int[2];
        mTabsContainer.getLocationOnScreen(containerLocation);
        float x = rawX - containerLocation[0];

        int tabCount = 0;
        for (int i = 0; i < mTabsContainer.getChildCount(); i++) {
            if (mTabsContainer.getChildAt(i).getTag() instanceof String) tabCount++;
        }

        int to = from;
        if (from > 0) {
            View left = mTabsContainer.getChildAt(from - 1);
            if (left.getTag() instanceof String
                    && x < (left.getLeft() + left.getRight()) / 2f) {
                to = from - 1;
            }
        }
        if (to == from && from < tabCount - 1) {
            View right = mTabsContainer.getChildAt(from + 1);
            if (right.getTag() instanceof String
                    && x > (right.getLeft() + right.getRight()) / 2f) {
                to = from + 1;
            }
        }

        if (to == from) return;
        mTabsContainer.removeViewAt(from);
        mTabsContainer.addView(dragged, to);
    }

    private void persistCurrentOrder() {
        ArrayList<String> ids = new ArrayList<>();
        for (int i = 0; i < mTabsContainer.getChildCount(); i++) {
            Object tag = mTabsContainer.getChildAt(i).getTag();
            if (tag instanceof String) ids.add((String) tag);
        }
        mRepository.reorderTabs(ids);
    }

    private void showTabMenu(FloatingHeaderView parent, PrimeDrawerTab tab, View anchor) {
        ActivityContext activityContext = ActivityContext.lookupContext(getContext());
        if (activityContext == null) return;
        ArrayList<OptionsPopupView.OptionItem> items = new ArrayList<>();

        items.add(option("Réorganiser", v -> {
            getContext().startActivity(PreferenceActivity.createIntent(
                    getContext(), PrimeDrawerCategories.INSTANCE));
            return true;
        }));
        items.add(option("Modifier la catégorie", v -> {
            getContext().startActivity(PreferenceActivity.createIntent(
                    getContext(), new PrimeDrawerCategory(tab.getId())));
            return true;
        }));
        if (!tab.isSystem()) {
            items.add(option(R.string.app_drawer_folder, v -> {
                getContext().startActivity(PreferenceActivity.createIntent(
                        getContext(), new PrimeDrawerCategoryFolders(tab.getId())));
                return true;
            }));
        }
        items.add(option("Options du tiroir", v -> {
            getContext().startActivity(PreferenceActivity.createIntent(
                    getContext(), AppDrawer.INSTANCE));
            return true;
        }));
        if (!tab.getId().equals(mRepository.getConfiguration().getDefaultTabId())) {
            items.add(option(R.string.prime_tab_set_default, v -> {
                mRepository.setDefaultTab(tab.getId());
                return true;
            }));
        }

        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        RectF target = new RectF(location[0], location[1],
                location[0] + anchor.getWidth(), location[1] + anchor.getHeight());
        mTabPopup = OptionsPopupView.show(activityContext, target, items, false);
    }

    private void showAppsDialog(FloatingHeaderView parent, PrimeDrawerTab tab) {
        if (!(parent.getParent() instanceof ActivityAllAppsContainerView)) return;
        ActivityAllAppsContainerView<?> allApps = (ActivityAllAppsContainerView<?>) parent.getParent();
        AppInfo[] apps = allApps.getAppsStore().getApps();
        Arrays.sort(apps = apps.clone(), Comparator.comparing(
                app -> app.title == null ? "" : app.title.toString(),
                String.CASE_INSENSITIVE_ORDER));

        Set<String> selected = new HashSet<>(tab.getApps());
        LinearLayout list = new LinearLayout(getContext());
        list.setOrientation(LinearLayout.VERTICAL);
        int horizontalPadding = dp(16);
        list.setPadding(horizontalPadding, dp(8), horizontalPadding, dp(8));

        for (AppInfo app : apps) {
            CheckBox checkBox = new CheckBox(getContext());
            String key = app.toComponentKey().toString();
            checkBox.setText(app.title);
            android.graphics.drawable.Drawable icon = app.newIcon(getContext());
            int iconSize = dp(32);
            icon.setBounds(0, 0, iconSize, iconSize);
            checkBox.setCompoundDrawablesRelative(icon, null, null, null);
            checkBox.setCompoundDrawablePadding(dp(12));
            TypedValue textColor = new TypedValue();
            if (getContext().getTheme().resolveAttribute(
                    android.R.attr.textColorPrimary, textColor, true)) {
                if (textColor.resourceId != 0) {
                    checkBox.setTextColor(getContext().getColorStateList(textColor.resourceId));
                } else {
                    checkBox.setTextColor(textColor.data);
                }
            }
            checkBox.setTag(key);
            checkBox.setChecked(selected.contains(key));
            checkBox.setPadding(dp(8), dp(4), dp(8), dp(4));
            list.addView(checkBox, new LinearLayout.LayoutParams(
                    LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        }

        ScrollView scroll = new ScrollView(getContext());
        scroll.addView(list);
        AlertDialog dialog = new AlertDialog.Builder(getContext())
                .setTitle(tab.getTitle())
                .setView(scroll)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        dialog.setOnShowListener(ignored ->
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
                    Set<com.android.launcher3.util.ComponentKey> keys = new HashSet<>();
                    for (int i = 0; i < list.getChildCount(); i++) {
                        View child = list.getChildAt(i);
                        if (child instanceof CheckBox && ((CheckBox) child).isChecked()) {
                            com.android.launcher3.util.ComponentKey key =
                                    com.android.launcher3.util.ComponentKey.fromString((String) child.getTag());
                            if (key != null) keys.add(key);
                        }
                    }
                    mRepository.setTabApps(tab.getId(), keys);
                    dialog.dismiss();
                    parent.onPrimeDrawerTabSelected();
                }));
        dialog.show();
    }

    private OptionsPopupView.OptionItem option(String label, View.OnLongClickListener action) {
        return new OptionsPopupView.OptionItem(
                label,
                new ColorDrawable(android.graphics.Color.TRANSPARENT),
                LauncherEvent.IGNORE,
                action);
    }

    private OptionsPopupView.OptionItem optionUnimplemented(int labelRes) {
        return new OptionsPopupView.OptionItem(
                getContext().getString(labelRes) + "*",
                new ColorDrawable(android.graphics.Color.TRANSPARENT),
                LauncherEvent.IGNORE,
                v -> false);
    }

    private OptionsPopupView.OptionItem option(int labelRes, View.OnLongClickListener action) {
        return new OptionsPopupView.OptionItem(
                getContext().getString(labelRes),
                new ColorDrawable(android.graphics.Color.TRANSPARENT),
                LauncherEvent.IGNORE,
                action);
    }

    private String getSystemTabLabel(PrimeDrawerTab tab) {
        return PrimeDrawerTabsRepository.ALL_TAB_ID.equals(tab.getId())
                ? getContext().getString(R.string.prime_tab_all)
                : getContext().getString(R.string.prime_tab_unclassified);
    }

    private void showRenameTabDialog(FloatingHeaderView parent, PrimeDrawerTab tab) {
        EditText input = new EditText(getContext());
        input.setText(tab.getTitle());
        input.setSelectAllOnFocus(true);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);

        int horizontalPadding = dp(24);
        LinearLayout container = new LinearLayout(getContext());
        container.setPadding(horizontalPadding, 0, horizontalPadding, 0);
        container.addView(input, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = new AlertDialog.Builder(getContext())
                .setTitle(R.string.prime_tab_rename)
                .setView(container)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.prime_tab_rename_action, null)
                .create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
                String title = input.getText().toString().trim();
                if (title.isEmpty()) {
                    input.setError(getContext().getString(R.string.prime_tab_name_required));
                    return;
                }
                mRepository.renameTab(tab.getId(), title);
                dialog.dismiss();
                refresh(parent);
                parent.onPrimeDrawerTabSelected();
            });
            input.requestFocus();
            dialog.getWindow().setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        });
        dialog.show();
    }

    private void showDeleteTabDialog(FloatingHeaderView parent, PrimeDrawerTab tab) {
        new AlertDialog.Builder(getContext())
                .setTitle(R.string.prime_tab_delete_confirm_title)
                .setMessage(getContext().getString(
                        R.string.prime_tab_delete_confirm_message, tab.getTitle()))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.prime_tab_delete, (dialog, which) -> {
                    mRepository.deleteTab(tab.getId());
                    refresh(parent);
                    parent.onPrimeDrawerTabSelected();
                })
                .show();
    }

    private void showCreateTabDialog(FloatingHeaderView parent) {
        EditText input = new EditText(getContext());
        input.setHint(R.string.prime_tab_name_hint);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);

        int horizontalPadding = dp(24);
        LinearLayout container = new LinearLayout(getContext());
        container.setPadding(horizontalPadding, 0, horizontalPadding, 0);
        container.addView(input, new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = new AlertDialog.Builder(getContext())
                .setTitle(R.string.prime_tab_create)
                .setView(container)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.prime_tab_create_action, null)
                .create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
                String title = input.getText().toString().trim();
                if (title.isEmpty()) {
                    input.setError(getContext().getString(R.string.prime_tab_name_required));
                    return;
                }
                PrimeDrawerTab tab = mRepository.createTab(title);
                mRepository.setSelectedTab(tab.getId());
                dialog.dismiss();
                refresh(parent);
                parent.onPrimeDrawerTabSelected();
                post(() -> fullScroll(FOCUS_RIGHT));
            });
            input.requestFocus();
            dialog.getWindow().setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        });
        dialog.show();
    }

    private TextView addPill(String label, boolean selected, @Nullable Integer selectedColor,
            @Nullable String tabId, boolean compactAction, Runnable action) {
        TextView pill = new TextView(getContext());
        pill.setText(label);
        pill.setGravity(Gravity.CENTER);
        pill.setMinHeight(dp(48));
        pill.setMinWidth(compactAction ? dp(40) : dp(88));
        pill.setPadding(compactAction ? dp(10) : dp(18), 0, compactAction ? dp(10) : dp(18), 0);

        createPillStyle(selected, selectedColor, tabId, true).apply(pill);
        pill.setOnClickListener(v -> action.run());

        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(compactAction ? dp(40) : LayoutParams.WRAP_CONTENT, dp(48));
        params.setMarginEnd(dp(8));
        mTabsContainer.addView(pill, params);
        return pill;
    }

    @Nullable
    private Integer resolveModeTabColor() {
        // A Tabs-mode color is an explicit override only. "Managed by Lawnchair" is stored as
        // null and must continue to the global master Tabs color in resolveDefaultTabColor().
        com.android.launcher3.InvariantDeviceProfile.GridOption grid =
                com.android.launcher3.InvariantDeviceProfile.INSTANCE.get(getContext()).closestProfile;
        Integer override = new PrimeDrawerModePreferences(getContext())
                .get(grid, PrimeDrawerMode.TABS)
                .getDefaultTabsColor();
        return override;
    }

    private int resolveDefaultTabColor() {
        // Category and Tabs-mode overrides are resolved before this method. The semantic theme
        // role is now the single shared master; the old tabsColor preference is intentionally
        // ignored here so a stale legacy value cannot shadow the selected theme.
        app.lawnchair.theme.ThemeProfile profile =
                app.lawnchair.theme.ThemeProfile.Companion.current(getContext());
        app.lawnchair.theme.ThemeVariant variant =
                app.lawnchair.theme.ThemeAppearanceModeKt.effectiveThemeVariant(getContext());
        return app.lawnchair.theme.ThemeColors.INSTANCE.resolve(
                getContext(), profile,
                app.lawnchair.theme.ThemeColorRole.TABS_CATEGORY_ACTIVE_BACKGROUND, variant);
    }

    private int resolveTabTextColor(int backgroundColor, boolean selected, String tabId) {
        app.lawnchair.theme.ThemeProfile profile =
                app.lawnchair.theme.ThemeProfile.Companion.current(getContext());
        app.lawnchair.theme.ThemeVariant variant =
                app.lawnchair.theme.ThemeAppearanceModeKt.effectiveThemeVariant(getContext());
        app.lawnchair.theme.ThemeColorRole role = selected
                ? app.lawnchair.theme.ThemeColorRole.TABS_CATEGORY_ACTIVE_TEXT
                : app.lawnchair.theme.ThemeColorRole.TABS_CATEGORY_INACTIVE_TEXT;
        // A category's explicit text choice must win even if the parent theme
        // has never been customized. Resolve against this pill's own category ID.
        if (tabId != null) {
            app.lawnchair.theme.color.ColorOption categoryChoice =
                    new app.lawnchair.theme.CategoryThemeColorOverrides(getContext())
                            .get(tabId, profile, variant, role);
            if (categoryChoice != app.lawnchair.theme.color.ColorOption.Default.INSTANCE) {
                return app.lawnchair.theme.ThemeColors.INSTANCE.resolveForCategory(
                        getContext(), profile, role, variant, tabId);
            }
        }
        app.lawnchair.theme.ThemeColorOverrides overrides =
                new app.lawnchair.theme.ThemeColorOverrides(getContext());
        app.lawnchair.theme.color.ColorOption choice = overrides.get(profile, variant, role);
        if (choice == app.lawnchair.theme.color.ColorOption.Default.INSTANCE) {
            // Preserve the existing default and legacy customization until each new role
            // is explicitly customized. New active/inactive selections take precedence.
            app.lawnchair.theme.color.ColorOption legacy = overrides.get(profile, variant,
                    app.lawnchair.theme.ThemeColorRole.TABS_CATEGORY_TEXT);
            if (legacy != app.lawnchair.theme.color.ColorOption.Default.INSTANCE) {
                return app.lawnchair.theme.ThemeColors.INSTANCE.resolve(getContext(), profile,
                        app.lawnchair.theme.ThemeColorRole.TABS_CATEGORY_TEXT, variant);
            }
            double luminance = androidx.core.graphics.ColorUtils.calculateLuminance(
                    androidx.core.graphics.ColorUtils.compositeColors(backgroundColor,
                            variant == app.lawnchair.theme.ThemeVariant.DARK
                                    ? 0xFF000000 : 0xFFFFFFFF));
            double blackContrast = (luminance + 0.05) / 0.05;
            double whiteContrast = 1.05 / (luminance + 0.05);
            return blackContrast >= whiteContrast ? 0xFF111111 : 0xFFFFFFFF;
        }
        if (choice == app.lawnchair.theme.color.ColorOption.AutomaticBlackWhite.INSTANCE) {
            int opaque = androidx.core.graphics.ColorUtils.compositeColors(backgroundColor,
                    variant == app.lawnchair.theme.ThemeVariant.DARK ? 0xFF000000 : 0xFFFFFFFF);
            double luminance = androidx.core.graphics.ColorUtils.calculateLuminance(opaque);
            return (luminance + 0.05) / 0.05 >= 1.05 / (luminance + 0.05)
                    ? 0xFF111111 : 0xFFFFFFFF;
        }
        return app.lawnchair.theme.ThemeColors.resolveIconLabelColorForVariant(
                getContext(), role, backgroundColor, variant);
    }

    private int resolveInactiveTabColor() {
        com.android.launcher3.InvariantDeviceProfile.GridOption grid =
                com.android.launcher3.InvariantDeviceProfile.INSTANCE.get(getContext()).closestProfile;
        Integer modeOverride = new PrimeDrawerModePreferences(getContext())
                .get(grid, PrimeDrawerMode.TABS)
                .getDefaultInactiveTabsColor();
        if (modeOverride != null) return modeOverride;

        // Same master rule as the active tab: mode/category overrides stay above the theme,
        // while obsolete global tab-color preferences no longer interfere underneath it.
        app.lawnchair.theme.ThemeProfile profile =
                app.lawnchair.theme.ThemeProfile.Companion.current(getContext());
        app.lawnchair.theme.ThemeVariant variant =
                app.lawnchair.theme.ThemeAppearanceModeKt.effectiveThemeVariant(getContext());
        return app.lawnchair.theme.ThemeColors.INSTANCE.resolve(
                getContext(), profile,
                app.lawnchair.theme.ThemeColorRole.TABS_CATEGORY_INACTIVE_BACKGROUND, variant);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public int getExpectedHeight() {
        return mPrefs.getDrawerTabsEnabled().get() ? dp(48) : 0;
    }

    @Override
    public boolean shouldDraw() {
        return mPrefs.getDrawerTabsEnabled().get();
    }

    @Override
    public boolean hasVisibleContent() {
        return shouldDraw();
    }

    @Override
    public void setVerticalScroll(int scroll, boolean isScrolledOut) {
        // Prime category tabs are navigation, not disposable floating content. FloatingHeaderView
        // moves upward as the app list scrolls, so cancel that movement here to keep this row
        // pinned at the top of the drawer instead of scrolling out with prediction/header rows.
        int headerTranslation = mHeaderParent != null
                ? Math.round(mHeaderParent.getTranslationY())
                : scroll;
        setTranslationY(-headerTranslation);
        mIsScrolledOut = false;
        setVisibility(mDrawerSearchActive ? GONE : (mPrefs.getDrawerTabsEnabled().get() ? VISIBLE : GONE));
    }

    @Override
    public Class<PrimeDrawerTabsView> getTypeClass() {
        return PrimeDrawerTabsView.class;
    }

    @Override
    public View getFocusedChild() {
        return null;
    }
}
