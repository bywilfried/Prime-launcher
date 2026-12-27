/*
 * Copyright (C) 2017 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.launcher3.allapps;

import static com.android.launcher3.allapps.FloatingHeaderRow.NO_ROWS;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Point;
import android.graphics.Rect;
import android.util.ArrayMap;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.android.launcher3.BubbleTextView;
import com.android.launcher3.Flags;
import com.android.launcher3.Insettable;
import com.android.launcher3.R;
import com.android.launcher3.PrimeDebugLog;
import com.android.launcher3.allapps.ActivityAllAppsContainerView.AdapterHolder;
import com.android.launcher3.util.PluginManagerWrapper;
import com.android.launcher3.views.ActivityContext;
import com.android.launcher3.workprofile.PersonalWorkSlidingTabStrip;
import com.android.systemui.plugins.AllAppsRow;
import com.android.systemui.plugins.AllAppsRow.OnHeightUpdatedListener;
import com.android.systemui.plugins.PluginListener;
import app.lawnchair.preferences2.PreferenceCacheExtensionsKt;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;

import app.lawnchair.preferences2.PreferenceManager2;
import app.lawnchair.prime.drawer.PrimeDrawerTabsRepository;
import app.lawnchair.prime.drawer.PrimeDrawerTabsView;
import app.lawnchair.prime.drawer.PrimeDrawerVisualOverrides;

public class FloatingHeaderView extends LinearLayout implements
        ValueAnimator.AnimatorUpdateListener, PluginListener<AllAppsRow>, Insettable,
        OnHeightUpdatedListener {

    private final Rect mRVClip = new Rect(0, 0, Integer.MAX_VALUE, Integer.MAX_VALUE);
    private final Rect mHeaderClip = new Rect(0, 0, Integer.MAX_VALUE, Integer.MAX_VALUE);
    private final ValueAnimator mAnimator = ValueAnimator.ofInt(0, 0);
    private final Point mTempOffset = new Point();
    private final RecyclerView.OnScrollListener mOnScrollListener =
            new RecyclerView.OnScrollListener() {
                @Override
                public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {}

                @Override
                public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                    if (rv != mCurrentRV) {
                        return;
                    }

                    if (mAnimator.isStarted()) {
                        mAnimator.cancel();
                    }

                    int current = -mCurrentRV.computeVerticalScrollOffset();
                    boolean headerCollapsed = mHeaderCollapsed;
                    moved(current);
                    applyVerticalMove();
                    if (headerCollapsed != mHeaderCollapsed) {
                        ActivityAllAppsContainerView<?> parent =
                                (ActivityAllAppsContainerView<?>) getParent();
                        parent.invalidateHeader();
                    }
                }
            };

    protected final Map<AllAppsRow, PluginHeaderRow> mPluginRows = new ArrayMap<>();

    // These two values are necessary to ensure that the header protection is drawn correctly.
    private final int mTabsAdditionalPaddingTop;
    private final int mTabsAdditionalPaddingBottom;

    protected PersonalWorkSlidingTabStrip mTabLayout;
    private AllAppsRecyclerView mMainRV;
    private AllAppsRecyclerView mWorkRV;
    private SearchRecyclerView mSearchRV;
    private AllAppsRecyclerView mCurrentRV;
    protected int mSnappedScrolledY;
    private int mTranslationY;

    private boolean mForwardToRecyclerView;

    protected boolean mTabsHidden;
    protected int mMaxTranslation;

    // Whether the header has been scrolled off-screen.
    private boolean mHeaderCollapsed;
    // Whether floating rows like predicted apps are hidden.
    private boolean mFloatingRowsCollapsed;
    // Total height of all current floating rows. Collapsed rows == 0 height.
    private int mFloatingRowsHeight;
    // Offset of search bar. Adds to the floating view height when multi-line is supported.
    private int mSearchBarOffset = 0;

    // This is initialized once during inflation and stays constant after that. Fixed views
    // cannot be added or removed dynamically.
    private FloatingHeaderRow[] mFixedRows = NO_ROWS;

    // Array of all fixed rows and plugin rows. This is initialized every time a plugin is
    // enabled or disabled, and represent the current set of all rows.
    private FloatingHeaderRow[] mAllRows = NO_ROWS;

    private final PreferenceManager2 pref2;

    public FloatingHeaderView(@NonNull Context context) {
        this(context, null);
    }

    public FloatingHeaderView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        mTabsAdditionalPaddingTop = context.getResources()
                .getDimensionPixelSize(R.dimen.all_apps_header_top_adjustment);
        mTabsAdditionalPaddingBottom = context.getResources()
                .getDimensionPixelSize(R.dimen.all_apps_header_bottom_adjustment);
        pref2 = PreferenceManager2.getInstance(context);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        mTabLayout = findViewById(R.id.tabs);

        // Find all floating header rows.
        ArrayList<FloatingHeaderRow> rows = new ArrayList<>();
        int count = getChildCount();
        for (int i = 0; i < count; i++) {
            View child = getChildAt(i);
            if (child instanceof FloatingHeaderRow) {
                rows.add((FloatingHeaderRow) child);
            }
        }
        mFixedRows = rows.toArray(new FloatingHeaderRow[rows.size()]);
        mAllRows = mFixedRows;
        updateFloatingRowsHeight();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        PluginManagerWrapper.INSTANCE.get(getContext()).addPluginListener(this,
                AllAppsRow.class, true /* allowMultiple */);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        PluginManagerWrapper.INSTANCE.get(getContext()).removePluginListener(this);
    }

    private void recreateAllRowsArray() {
        int pluginCount = mPluginRows.size();
        if (pluginCount == 0) {
            mAllRows = mFixedRows;
        } else {
            int count = mFixedRows.length;
            mAllRows = new FloatingHeaderRow[count + pluginCount];
            for (int i = 0; i < count; i++) {
                mAllRows[i] = mFixedRows[i];
            }

            for (PluginHeaderRow row : mPluginRows.values()) {
                mAllRows[count] = row;
                count++;
            }
        }
        updateFloatingRowsHeight();
    }

    @Override
    public void onPluginConnected(AllAppsRow allAppsRowPlugin, Context context) {
        if (mPluginRows.containsKey(allAppsRowPlugin)) {
            // Plugin has already been connected
            return;
        }
        PluginHeaderRow headerRow = new PluginHeaderRow(allAppsRowPlugin, this);
        addView(headerRow.mView, indexOfChild(mTabLayout));
        mPluginRows.put(allAppsRowPlugin, headerRow);
        recreateAllRowsArray();
        allAppsRowPlugin.setOnHeightUpdatedListener(this);
    }

    @Override
    public void onHeightUpdated() {
        int oldMaxHeight = mMaxTranslation;
        updateExpectedHeight();

        if (mMaxTranslation != oldMaxHeight || mFloatingRowsCollapsed) {
            ActivityAllAppsContainerView parent = (ActivityAllAppsContainerView) getParent();
            if (parent != null) {
                parent.setupHeader();
            }
        }
    }

    /**
     * Offset floating rows height by search bar
     */
    void updateSearchBarOffset(int offset) {
        mSearchBarOffset = offset;
        onHeightUpdated();
    }

    @Override
    public void onPluginDisconnected(AllAppsRow plugin) {
        PluginHeaderRow row = mPluginRows.get(plugin);
        if (row == null) {
            return;
        }
        removeView(row.mView);
        mPluginRows.remove(plugin);
        recreateAllRowsArray();
        onHeightUpdated();
    }

    @Override
    public View getFocusedChild() {
        for (FloatingHeaderRow row : mAllRows) {
            if (row.hasVisibleContent() && row.isVisible()) {
                return row.getFocusedChild();
            }
        }
        return null;
    }

    void setup(AllAppsRecyclerView mainRV, AllAppsRecyclerView workRV, SearchRecyclerView searchRV,
            int activeRV, boolean tabsHidden) {
        for (FloatingHeaderRow row : mAllRows) {
            row.setup(this, mAllRows, tabsHidden);
        }

        mTabsHidden = tabsHidden;
        maybeSetTabVisibility(VISIBLE);
        updateExpectedHeight();
        mMainRV = mainRV;
        mWorkRV = workRV;
        mSearchRV = searchRV;
        setActiveRV(activeRV);
        reset(false);
    }

    /** Whether this header has been set up previously. */
    boolean isSetUp() {
        return mMainRV != null;
    }

    /** Set the active AllApps RV which will adjust the alpha of the header when scrolled. */
    void setActiveRV(int rvType) {
        if (mCurrentRV != null) {
            mCurrentRV.removeOnScrollListener(mOnScrollListener);
        }
        mCurrentRV =
                rvType == AdapterHolder.MAIN ? mMainRV
                : rvType == AdapterHolder.WORK ? mWorkRV : mSearchRV;
        if (rvType != AdapterHolder.SEARCH
                && getParent() instanceof ActivityAllAppsContainerView<?> parent) {
            mCurrentRV = parent.getPrimeVisibleRecyclerViewForHeader(mCurrentRV);
        }
        if (mCurrentRV != null) mCurrentRV.addOnScrollListener(mOnScrollListener);
        maybeSetTabVisibility(rvType == AdapterHolder.SEARCH ? GONE : VISIBLE);
    }

    /** Update tab visibility to the given state, only if tabs are active (work profile exists). */
    void maybeSetTabVisibility(int visibility) {
        mTabLayout.setVisibility(mTabsHidden ? GONE : visibility);
    }

    private void updateExpectedHeight() {
        updateFloatingRowsHeight();
        mMaxTranslation = 0;
        boolean shouldAddSearchBarHeight = mSearchBarOffset > 0 && !Flags.floatingSearchBar();
        if (shouldAddSearchBarHeight) {
            mMaxTranslation += mSearchBarOffset;
        }
        if (mFloatingRowsCollapsed) {
            return;
        }
        mMaxTranslation += mFloatingRowsHeight;
        if (!mTabsHidden) {
            mMaxTranslation += mTabsAdditionalPaddingBottom
                    + getResources().getDimensionPixelSize(R.dimen.all_apps_tabs_margin_top);
        }
    }

    int getMaxTranslation() {
        if (mMaxTranslation == 0 && (mTabsHidden || mFloatingRowsCollapsed)) {
            return getResources().getDimensionPixelSize(R.dimen.all_apps_search_bar_bottom_padding);
        } else if (mMaxTranslation > 0 && mTabsHidden) {
            return mMaxTranslation + getPaddingTop();
        } else {
            return mMaxTranslation;
        }
    }

    private boolean canSnapAt(int currentScrollY) {
        return Math.abs(currentScrollY) <= mMaxTranslation;
    }

    private void moved(final int currentScrollY) {
        if (mHeaderCollapsed) {
            if (currentScrollY <= mSnappedScrolledY) {
                if (canSnapAt(currentScrollY)) {
                    mSnappedScrolledY = currentScrollY;
                }
            } else {
                mHeaderCollapsed = false;
            }
            mTranslationY = currentScrollY;
        } else {
            mTranslationY = currentScrollY - mSnappedScrolledY - mMaxTranslation;

            // update state vars
            if (mTranslationY >= 0) { // expanded: must not move down further
                mTranslationY = 0;
                mSnappedScrolledY = currentScrollY - mMaxTranslation;
            } else if (mTranslationY <= -mMaxTranslation) { // hide or stay hidden
                mHeaderCollapsed = true;
                mSnappedScrolledY = -mMaxTranslation;
            }
        }
    }

    protected void applyVerticalMove() {
        if (mCurrentRV == null) return;
        int uncappedTranslationY = mTranslationY;
        mTranslationY = Math.max(mTranslationY, -mMaxTranslation);

        if (mFloatingRowsCollapsed || uncappedTranslationY < mTranslationY - getPaddingTop()) {
            // we hide it completely if already capped (for opening search anim)
            for (FloatingHeaderRow row : mAllRows) {
                row.setVerticalScroll(0, true /* isScrolledOut */);
            }
        } else {
            for (FloatingHeaderRow row : mAllRows) {
                row.setVerticalScroll(uncappedTranslationY, false /* isScrolledOut */);
            }
        }

        mTabLayout.setTranslationY(mTranslationY);

        int clipTop = getPaddingTop() - mTabsAdditionalPaddingTop;
        if (mTabsHidden) {
            // Add back spacing that is otherwise covered by the tabs.
            clipTop += mTabsAdditionalPaddingTop;
        }
        int recyclerClipTop = mTabsHidden || mFloatingRowsCollapsed ? clipTop : 0;
        // Prime category tabs are independent from Lawnchair's Personal/Work tabs. Do not gate
        // their clipping on mTabsHidden: on devices without a Work profile mTabsHidden is true,
        // but Prime Tabs still need to protect the suggestions/category header from app rows.
        if (!mFloatingRowsCollapsed) {
            for (FloatingHeaderRow row : mAllRows) {
                if (row instanceof PrimeDrawerTabsView && row.hasVisibleContent()) {
                    View primeTabsView = (View) row;
                    // Clip bounds are expressed in RecyclerView-local coordinates, while the
                    // Prime tabs row is a child of this header. Measure both views in the same
                    // window coordinate space, then convert the rendered tabs bottom back into
                    // RecyclerView-local coordinates. getLocationInWindow() also accounts for
                    // the counter-translation that keeps Prime tabs pinned while scrolling.
                    int[] primeTabsLocation = new int[2];
                    int[] recyclerLocation = new int[2];
                    primeTabsView.getLocationInWindow(primeTabsLocation);
                    mCurrentRV.getLocationInWindow(recyclerLocation);
                    int primeTabsBottomInRecycler =
                            primeTabsLocation[1] + primeTabsView.getHeight() - recyclerLocation[1];
                    recyclerClipTop = Math.max(recyclerClipTop, primeTabsBottomInRecycler);
                    break;
                }
            }
        }
        mRVClip.top = recyclerClipTop;
        mHeaderClip.top = clipTop;
        // clipping on a draw might cause additional redraw
        setClipBounds(mHeaderClip);
        if (mMainRV != null) {
            mMainRV.setClipBounds(mRVClip);
        }
        if (mWorkRV != null) {
            mWorkRV.setClipBounds(mRVClip);
        }
        if (mSearchRV != null) {
            mSearchRV.setClipBounds(mRVClip);
        }
        if (mCurrentRV != mMainRV && mCurrentRV != mWorkRV && mCurrentRV != mSearchRV) {
            mCurrentRV.setClipBounds(mRVClip);
        }
    }

    /**
     * Hides all the floating rows
     */
    public void setFloatingRowsCollapsed(boolean collapsed) {
        if (mFloatingRowsCollapsed == collapsed) {
            return;
        }

        mFloatingRowsCollapsed = collapsed;
        onHeightUpdated();
    }

    public int getClipTop() {
        return mHeaderClip.top;
    }

    public void reset(boolean animate) {
        if (mAnimator.isStarted()) {
            mAnimator.cancel();
        }
        boolean rememberPosition = getParent() instanceof ActivityAllAppsContainerView<?> parent
                ? parent.shouldRememberDrawerPosition(mCurrentRV)
                : PreferenceCacheExtensionsKt.firstCached(pref2.getRememberPosition());
        int targetTranslationY = 0;
        if (rememberPosition && mCurrentRV != null && mCurrentRV != mSearchRV) {
            int currentScroll = mCurrentRV.computeVerticalScrollOffset();
            targetTranslationY = Math.max(-Math.max(0, currentScroll), -mMaxTranslation);
        }
        mHeaderCollapsed = targetTranslationY <= -mMaxTranslation && mMaxTranslation > 0;
        mSnappedScrolledY = -mMaxTranslation;
        if (animate) {
            mAnimator.setIntValues(mTranslationY, targetTranslationY);
            mAnimator.removeUpdateListener(this);
            mAnimator.addUpdateListener(this);
            mAnimator.setDuration(150);
            mAnimator.start();
        } else {
            mTranslationY = targetTranslationY;
            applyVerticalMove();
        }
        if (!rememberPosition && mCurrentRV != null && mCurrentRV != mSearchRV) {
            mCurrentRV.scrollToTopIgnoringSavedPosition();
        }
    }

    public boolean isExpanded() {
        return !mHeaderCollapsed;
    }

    int getCurrentRVScrollOffset() {
        return mCurrentRV != null && mCurrentRV != mSearchRV
                ? Math.max(0, mCurrentRV.computeVerticalScrollOffset()) : 0;
    }

    /** Returns true if personal/work tabs are currently in use. */
    public boolean usingTabs() {
        return !mTabsHidden;
    }

    public void onPrimeDrawerTabSelected() {
        onPrimeDrawerTabSelected(0);
    }

    public void onPrimeDrawerTabSelected(int direction) {
        ActivityAllAppsContainerView<?> container =
                getParent() instanceof ActivityAllAppsContainerView
                        ? (ActivityAllAppsContainerView<?>) getParent() : null;
        AllAppsRecyclerView main = container != null
                ? container.getPrimeVisibleRecyclerView(mMainRV) : mMainRV;
        refreshPrimeRecyclerView(main, direction);
        // The promoted page belongs to the currently active profile. Keep the ordinary work
        // holder refresh only when it is a distinct page.
        if (mWorkRV != main) {
            refreshPrimeRecyclerView(mWorkRV, direction);
        }
    }

    private void refreshPrimeRecyclerView(@Nullable AllAppsRecyclerView rv, int direction) {
        if (rv == null || rv.getApps() == null) return;

        rv.animate().cancel();
        rv.setTranslationX(0f);
        rv.setAlpha(1f);

        // Resolve and install the destination grid before rebuilding its adapter items.
        // Prime's swipe preview already follows this order. Keeping the live page on the same
        // sequence prevents it from being rebuilt once with the previous tab's column geometry
        // and then shifting when the destination column count is applied at handoff.
        PrimeDrawerVisualOverrides primeOverrides =
                new PrimeDrawerTabsRepository(getContext()).getSelectedTabVisualOverrides();
        ActivityAllAppsContainerView<?> container =
                (ActivityAllAppsContainerView<?>) getParent();
        ActivityAllAppsContainerView.PrimePreparedDrawerPage preparedPage =
                container.prepareSelectedPrimeDrawerPage();
        if (rv.getAdapter() instanceof BaseAllAppsAdapter) {
            BaseAllAppsAdapter<?> adapter = (BaseAllAppsAdapter<?>) rv.getAdapter();
            adapter.setAppsPerRow(preparedPage.appsPerRow);
            adapter.setPrimePreparedVisualOverrides(preparedPage.visualOverrides);
        }
        rv.getApps().setNumAppsPerRowAllApps(preparedPage.appsPerRow);
        if (rv.getApps() instanceof app.lawnchair.allapps.LawnchairAlphabeticalAppsList) {
            app.lawnchair.allapps.LawnchairAlphabeticalAppsList<?> primeApps =
                    (app.lawnchair.allapps.LawnchairAlphabeticalAppsList<?>) rv.getApps();
            // A page promoted by swipe is still marked as a preview for that destination.
            // Direct navigation keeps this physical page visible, so return its model to live
            // selection mode before rebuilding; otherwise primePreviewTabId keeps filtering the
            // previous swiped category even though the pill/grid/background follow the new tab.
            primeApps.clearPrimePreviewTabIdForLiveSelection();
            primeApps.setPrimePreparedContent(preparedPage.content);
        }
        rv.getApps().onAppsUpdated();
        container.applyPrimeDrawerVisualOverrides();
        // onAppsUpdated() has already rebuilt/diffed the adapter items. Do not immediately
        // follow it with notifyDataSetChanged(): that forces a second full visible rebind exactly
        // when a Prime swipe lands, and its cost grows noticeably on larger categories.
        // Items newly bound by the diff receive the current overrides normally; cells that survive
        // the diff are updated directly below.
        if (rv.getAdapter() instanceof BaseAllAppsAdapter) {
            BaseAllAppsAdapter<?> adapter = (BaseAllAppsAdapter<?>) rv.getAdapter();
            for (int i = 0; i < rv.getChildCount(); i++) {
                View child = rv.getChildAt(i);
                if (child instanceof BubbleTextView) {
                    adapter.reapplyPrimeTabIconOverrides((BubbleTextView) child);
                }
            }
            // Prepared visuals are only pinned for this atomic handoff. Future ordinary updates
            // must resolve the then-current selected tab rather than retaining an old snapshot.
            adapter.setPrimePreparedVisualOverrides(null);
        }
        Boolean rememberPosition = primeOverrides != null ? primeOverrides.getRememberPosition() : null;
        boolean shouldRememberPosition = rememberPosition != null
                ? rememberPosition
                : PreferenceCacheExtensionsKt.firstCached(
                        PreferenceManager2.getInstance(getContext()).getRememberPosition());
        if (!shouldRememberPosition) {
            rv.scrollToTopIgnoringSavedPosition();
        }

        if (direction == 0 || rv.getWidth() == 0) return;

        float distance = rv.getWidth() * 0.12f;
        rv.setTranslationX(direction > 0 ? distance : -distance);
        rv.setAlpha(0.72f);
        rv.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(220)
                .start();
    }

    PersonalWorkSlidingTabStrip getTabLayout() {
        return mTabLayout;
    }

    /** Calculates the combined height of any floating rows (e.g. predicted apps, app divider). */
    private void updateFloatingRowsHeight() {
        mFloatingRowsHeight =
                Arrays.stream(mAllRows).mapToInt(FloatingHeaderRow::getExpectedHeight).sum();
    }

    /** Gets the combined height of any floating rows (e.g. predicted apps, app divider). */
    int getFloatingRowsHeight() {
        return mFloatingRowsHeight;
    }

    int getTabsAdditionalPaddingBottom() {
        return mTabsAdditionalPaddingBottom;
    }

    @Override
    public void onAnimationUpdate(ValueAnimator animation) {
        mTranslationY = (Integer) animation.getAnimatedValue();
        applyVerticalMove();
        if (getParent() instanceof ActivityAllAppsContainerView<?> parent) {
            parent.invalidateHeader();
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        calcOffset(mTempOffset);
        ev.offsetLocation(mTempOffset.x, mTempOffset.y);
        mForwardToRecyclerView = mCurrentRV.onInterceptTouchEvent(ev);
        ev.offsetLocation(-mTempOffset.x, -mTempOffset.y);
        return mForwardToRecyclerView || super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (mForwardToRecyclerView) {
            // take this view's and parent view's (view pager) location into account
            calcOffset(mTempOffset);
            event.offsetLocation(mTempOffset.x, mTempOffset.y);
            try {
                return mCurrentRV.onTouchEvent(event);
            } finally {
                event.offsetLocation(-mTempOffset.x, -mTempOffset.y);
            }
        } else {
            return super.onTouchEvent(event);
        }
    }

    private void calcOffset(Point p) {
        p.x = getLeft() - mCurrentRV.getLeft() - ((ViewGroup) mCurrentRV.getParent()).getLeft();
        p.y = getTop() - mCurrentRV.getTop() - ((ViewGroup) mCurrentRV.getParent()).getTop();
    }

    @Override
    public boolean hasOverlappingRendering() {
        return false;
    }

    @Override
    public void setInsets(Rect insets) {
        var dp =  ActivityContext.lookupContext(getContext()).getDeviceProfile();
        // LC-Note: same side padding as the apps list, so the rows line up with it.
        setPadding(dp.allAppsPadding.left, getPaddingTop(), dp.allAppsPadding.right,
                getPaddingBottom());
    }

    public <T extends FloatingHeaderRow> T findFixedRowByType(Class<T> type) {
        for (FloatingHeaderRow row : mAllRows) {
            if (row.getTypeClass() == type) {
                return (T) row;
            }
        }
        return null;
    }

    /**
     * Returns visible height of FloatingHeaderView contents requiring header protection or the
     * expected header protection height.
     */
    int getPeripheralProtectionHeight(boolean expected) {
        if (expected) {
            return getTabLayout().getBottom() - getPaddingTop() + getPaddingBottom()
                    - mMaxTranslation;
        }
        // we only want to show protection when work tab is available and header is either
        // collapsed or animating to/from collapsed state
        if (mTabsHidden || mFloatingRowsCollapsed || !mHeaderCollapsed) {
            return 0;
        }
        return Math.max(0,
                getTabLayout().getBottom() - getPaddingTop() + getPaddingBottom() + mTranslationY);
    }
}
