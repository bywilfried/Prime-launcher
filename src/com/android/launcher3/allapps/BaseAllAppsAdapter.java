/*
 * Copyright (C) 2022 The Android Open Source Project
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

import static android.view.View.GONE;

import static com.android.launcher3.allapps.SectionDecorationInfo.ROUND_BOTTOM_LEFT;
import static com.android.launcher3.allapps.SectionDecorationInfo.ROUND_BOTTOM_RIGHT;
import static com.android.launcher3.allapps.SectionDecorationInfo.ROUND_NOTHING;
import static com.android.launcher3.allapps.SectionDecorationInfo.ROUND_TOP_LEFT;
import static com.android.launcher3.allapps.SectionDecorationInfo.ROUND_TOP_RIGHT;
import static com.android.launcher3.allapps.UserProfileManager.STATE_DISABLED;
import static com.android.launcher3.allapps.UserProfileManager.STATE_ENABLED;

import android.content.Context;
import android.util.Log;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.View.OnFocusChangeListener;
import android.view.View.OnLongClickListener;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.android.launcher3.BubbleTextView;
import com.android.launcher3.R;
import com.android.launcher3.allapps.search.SearchAdapterProvider;
import com.android.launcher3.folder.FolderIcon;
import com.android.launcher3.model.data.AppInfo;
import com.android.launcher3.model.data.FolderInfo;
import com.android.launcher3.views.ActivityContext;

import java.util.Arrays;
import java.util.Objects;

import app.lawnchair.preferences.PreferenceManager;
import app.lawnchair.allapps.LawnchairAlphabeticalAppsList;
import app.lawnchair.prime.drawer.PrimeDrawerTabsRepository;
import app.lawnchair.prime.drawer.PrimeDrawerFolderVisualOverrides;
import app.lawnchair.prime.drawer.PrimeFolderLongPressHelper;
import app.lawnchair.prime.drawer.PrimeDrawerVisualOverrides;
import app.lawnchair.icons.shape.IconShape;
import app.lawnchair.preferences2.PreferenceManager2;
import app.lawnchair.preferences2.PreferenceCacheExtensionsKt;

/**
 * Adapter for all the apps.
 *
 * @param <T> Type of context inflating all apps.
 */
public abstract class BaseAllAppsAdapter<T extends Context & ActivityContext> extends
        RecyclerView.Adapter<BaseAllAppsAdapter.ViewHolder> {

    public static final String TAG = "BaseAllAppsAdapter";

    // A normal icon
    public static final int VIEW_TYPE_ICON = 1 << 1;
    // The message shown when there are no filtered results
    public static final int VIEW_TYPE_EMPTY_SEARCH = 1 << 2;
    // A divider that separates the apps list and the search market button
    public static final int VIEW_TYPE_ALL_APPS_DIVIDER = 1 << 3;

    public static final int VIEW_TYPE_WORK_EDU_CARD = 1 << 4;
    public static final int VIEW_TYPE_WORK_DISABLED_CARD = 1 << 5;
    public static final int VIEW_TYPE_PRIVATE_SPACE_HEADER = 1 << 6;
    public static final int VIEW_TYPE_PRIVATE_SPACE_SYS_APPS_DIVIDER = 1 << 7;
    public static final int VIEW_TYPE_BOTTOM_VIEW_TO_SCROLL_TO = 1 << 8;
    public static final int NEXT_ID = 9;

    // LC-Feature: Folder support in All Apps, can be any ID
    public static final int VIEW_TYPE_FOLDER = 1 << 10;

    // Common view type masks
    public static final int VIEW_TYPE_MASK_DIVIDER = VIEW_TYPE_ALL_APPS_DIVIDER;
    public static final int VIEW_TYPE_MASK_ICON = VIEW_TYPE_FOLDER | VIEW_TYPE_ICON;

    public static final int VIEW_TYPE_MASK_PRIVATE_SPACE_HEADER =
            VIEW_TYPE_PRIVATE_SPACE_HEADER;
    public static final int VIEW_TYPE_MASK_PRIVATE_SPACE_SYS_APPS_DIVIDER =
            VIEW_TYPE_PRIVATE_SPACE_SYS_APPS_DIVIDER;

    protected final SearchAdapterProvider<?> mAdapterProvider;
    @Nullable private PrimeDrawerVisualOverrides mPrimePreparedVisualOverrides;

    /** Pins Prime cell rendering to the same immutable destination snapshot as the swipe preview. */
    public void setPrimePreparedVisualOverrides(@Nullable PrimeDrawerVisualOverrides overrides) {
        mPrimePreparedVisualOverrides = overrides;
    }

    /**
     * ViewHolder for each icon.
     */
    public static class ViewHolder extends RecyclerView.ViewHolder {

        public ViewHolder(View v) {
            super(v);
        }
    }

    /** Sets the number of apps to be displayed in one row of the all apps screen. */
    public abstract void setAppsPerRow(int appsPerRow);

    /**
     * Info about a particular adapter item (can be either section or app)
     */
    public static class AdapterItem {
        /** Common properties */
        // The type of this item
        public final int viewType;

        // The row that this item shows up on
        public int rowIndex;
        // The index of this app in the row
        public int rowAppIndex;
        // The associated ItemInfoWithIcon for the item
        public AppInfo itemInfo = null;
        // Private App Decorator
        public SectionDecorationInfo decorationInfo = null;
        public AdapterItem(int viewType) {
            this.viewType = viewType;
        }

        // LC-Feature: Folder support in All Apps
        public FolderInfo folderInfo = new FolderInfo();
        private Object folderIdentity;
        private DrawerFolderSnapshot folderSnapshot;

        /**
         * Factory method for AppIcon AdapterItem
         */
        public static AdapterItem asApp(AppInfo appInfo) {
            AdapterItem item = new AdapterItem(VIEW_TYPE_ICON);
            item.itemInfo = appInfo;
            return item;
        }

        public static AdapterItem asAppWithDecorationInfo(AppInfo appInfo,
                SectionDecorationInfo decorationInfo) {
            AdapterItem item = asApp(appInfo);
            item.decorationInfo = decorationInfo;
            return item;
        }

        public static AdapterItem asFolder(FolderInfo folderInfo) {
            return asFolder(folderInfo, Arrays.asList("legacy", folderInfo.id,
                    folderInfo.id < 0 ? Objects.toString(folderInfo.title, "") : null), null);
        }

        /** Identity is supplied by the projection, not by a transient FolderInfo database id. */
        public static AdapterItem asFolder(FolderInfo folderInfo, Object identity,
                @Nullable Object visualState) {
            AdapterItem item = new AdapterItem(VIEW_TYPE_FOLDER);
            item.folderInfo = folderInfo;
            item.folderIdentity = identity;
            item.folderSnapshot = DrawerFolderSnapshot.capture(folderInfo, visualState);
            return item;
        }

        protected boolean isCountedForAccessibility() {
            return viewType == VIEW_TYPE_ICON || viewType == VIEW_TYPE_FOLDER;
        }

        /**
         * Returns true if the items represent the same object
         */
        public boolean isSameAs(AdapterItem other) {
            if (other.viewType != viewType || other.getClass() != getClass()) return false;
            if (viewType == VIEW_TYPE_FOLDER) {
                return folderIdentity != null && Objects.equals(folderIdentity, other.folderIdentity);
            }
            return true;
        }

        /**
         * This is called only if {@link #isSameAs} returns true to check if the contents are same
         * as well. Returning true will prevent redrawing of thee item.
         */
        public boolean isContentSame(AdapterItem other) {
            if (viewType == VIEW_TYPE_FOLDER) {
                return folderSnapshot != null && folderSnapshot.equals(other.folderSnapshot);
            }
            return itemInfo == null && other.itemInfo == null;
        }

        @Nullable
        public SectionDecorationInfo getDecorationInfo() {
            return decorationInfo;
        }

        /** Sets the alpha of the decorator for this item. */
        protected void setDecorationFillAlpha(int alpha) {
            if (decorationInfo == null || decorationInfo.getDecorationHandler() == null) {
                return;
            }
            decorationInfo.getDecorationHandler().setFillAlpha(alpha);
        }
    }

    protected final T mActivityContext;
    protected final AlphabeticalAppsList<T> mApps;
    // The text to show when there are no search results and no market search handler.
    protected int mAppsPerRow;

    protected final LayoutInflater mLayoutInflater;
    protected final OnClickListener mOnIconClickListener;
    protected final OnLongClickListener mOnIconLongClickListener;
    protected OnFocusChangeListener mIconFocusListener;

    public BaseAllAppsAdapter(T activityContext, LayoutInflater inflater,
            AlphabeticalAppsList<T> apps, SearchAdapterProvider<?> adapterProvider) {
        mActivityContext = activityContext;
        mApps = apps;
        mLayoutInflater = inflater;

        mOnIconClickListener = mActivityContext.getItemOnClickListener();
        mOnIconLongClickListener = mActivityContext.getAllAppsItemLongClickListener();

        mAdapterProvider = adapterProvider;
    }

    /** Checks if the passed viewType represents all apps divider. */
    public static boolean isDividerViewType(int viewType) {
        return isViewType(viewType, VIEW_TYPE_MASK_DIVIDER);
    }

    /** Checks if the passed viewType represents all apps icon. */
    public static boolean isIconViewType(int viewType) {
        return isViewType(viewType, VIEW_TYPE_MASK_ICON);
    }

    /** Checks if the passed viewType represents private space header. */
    public static boolean isPrivateSpaceHeaderView(int viewType) {
        return isViewType(viewType, VIEW_TYPE_MASK_PRIVATE_SPACE_HEADER);
    }

    /** Checks if the passed viewType represents private space system apps divider. */
    public static boolean isPrivateSpaceSysAppsDividerView(int viewType) {
        return isViewType(viewType, VIEW_TYPE_MASK_PRIVATE_SPACE_SYS_APPS_DIVIDER);
    }

    public void setIconFocusListener(OnFocusChangeListener focusListener) {
        mIconFocusListener = focusListener;
    }

    /**
     * Returns the layout manager.
     */
    public abstract RecyclerView.LayoutManager getLayoutManager();

    @Override
    public ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
        switch (viewType) {
            case VIEW_TYPE_ICON:
                int layout = mActivityContext.getDeviceProfile().inv.enableTwoLinesInAllApps
                        ? R.layout.all_apps_icon_twoline : R.layout.all_apps_icon;
                BubbleTextView icon = (BubbleTextView) mLayoutInflater.inflate(
                        layout, parent, false);
                icon.setLongPressTimeoutFactor(1f);
                icon.setOnFocusChangeListener(mIconFocusListener);
                icon.setOnClickListener(mOnIconClickListener);
                icon.setOnLongClickListener(mOnIconLongClickListener);
                // Ensure the all apps icon height matches the workspace icons in portrait mode.
                icon.getLayoutParams().height =
                        mActivityContext.getDeviceProfile().getAllAppsProfile().getCellHeightPx();
                return new ViewHolder(icon);
            case VIEW_TYPE_EMPTY_SEARCH:
                return new ViewHolder(mLayoutInflater.inflate(R.layout.all_apps_empty_search,
                        parent, false));
            case VIEW_TYPE_ALL_APPS_DIVIDER, VIEW_TYPE_PRIVATE_SPACE_SYS_APPS_DIVIDER:
                return new ViewHolder(mLayoutInflater.inflate(
                        R.layout.private_space_divider, parent, false));
            case VIEW_TYPE_WORK_EDU_CARD:
                return new ViewHolder(mLayoutInflater.inflate(
                        R.layout.work_apps_edu, parent, false));
            case VIEW_TYPE_WORK_DISABLED_CARD:
                return new ViewHolder(mLayoutInflater.inflate(
                        R.layout.work_apps_paused, parent, false));
            case VIEW_TYPE_PRIVATE_SPACE_HEADER:
                return new ViewHolder(mLayoutInflater.inflate(
                        R.layout.private_space_header, parent, false));
            case VIEW_TYPE_BOTTOM_VIEW_TO_SCROLL_TO:
                return new ViewHolder(new View(mActivityContext));
            case VIEW_TYPE_FOLDER:
                // LC-Feature: Folder support in All Apps
                FrameLayout fl = new FrameLayout(mActivityContext);
                fl.setLayoutParams(new RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        mActivityContext.getDeviceProfile().getAllAppsProfile().getCellHeightPx()));
                return new ViewHolder(fl);
            default:
                if (mAdapterProvider.isViewSupported(viewType)) {
                    return mAdapterProvider.onCreateViewHolder(mLayoutInflater, parent, viewType);
                }
                throw new RuntimeException("Unexpected view type" + viewType);
        }
    }

    @Override
    public void onBindViewHolder(ViewHolder holder, int position) {
        holder.itemView.setVisibility(View.VISIBLE);
        switch (holder.getItemViewType()) {
            case VIEW_TYPE_ICON: {
                AdapterItem adapterItem = mApps.getAdapterItems().get(position);
                BubbleTextView icon = (BubbleTextView) holder.itemView;
                icon.reset();
                // Retain profile identification in every drawer mode, including reused
                // holders and category pages. The bitmap drawable owns the single badge.
                icon.setSkipUserBadge(false);
                PrivateProfileManager privateProfileManager = mApps.getPrivateProfileManager();
                // Set the effective Prime shape before binding so the normal icon is drawn
                // directly with the correct view-local mask on its first frame.
                applyPrimeTabIconShape(icon);
                icon.applyFromApplicationInfo(adapterItem.itemInfo);
                applyPrimeTabIconOverrides(icon);
                applyPrimeTabCellHeight(icon);
                icon.setOnFocusChangeListener(mIconFocusListener);
                if (privateProfileManager != null) {
                    // Set the alpha of the private space icon to 0 upon expanding the header so the
                    // alpha can animate -> 1. This should only be in effect when doing a
                    // transitioning between Locked/Unlocked state.
                    boolean isPrivateSpaceItem =
                            privateProfileManager.isPrivateSpaceItem(adapterItem);
                    if (icon.getAlpha() == 0 || icon.getAlpha() == 1) {
                        icon.setAlpha(isPrivateSpaceItem
                                && privateProfileManager.isStateTransitioning()
                                && (privateProfileManager.isScrolling() ||
                                    privateProfileManager.getReadyToAnimate())
                                && privateProfileManager.getCurrentState() == STATE_ENABLED
                                ? 0 : 1);
                        Log.d(TAG, "onBindViewHolder: "
                                + "isPrivateSpaceItem: " + isPrivateSpaceItem
                        + " isStateTransitioning: " + privateProfileManager.isStateTransitioning()
                        + " isScrolling: " + privateProfileManager.isScrolling()
                        + " readyToAnimate: " + privateProfileManager.getReadyToAnimate()
                        + " currentState: " + privateProfileManager.getCurrentState()
                        + " currentAlpha: " + icon.getAlpha());
                    }
                    // Views can still be bounded before the app list is updated hence showing icons
                    // after collapsing.
                    if (privateProfileManager.getCurrentState() == STATE_DISABLED
                            && isPrivateSpaceItem) {
                        adapterItem.decorationInfo = null;
                        icon.setVisibility(GONE);
                    }
                }
                break;
            }
            case VIEW_TYPE_EMPTY_SEARCH: {
                AppInfo info = mApps.getAdapterItems().get(position).itemInfo;
                if (info != null) {
                    ((TextView) holder.itemView).setText(mActivityContext.getString(
                            R.string.all_apps_no_search_results, info.title));
                }
                break;
            }
            case VIEW_TYPE_PRIVATE_SPACE_HEADER:
                RelativeLayout psHeaderLayout = holder.itemView.findViewById(
                        R.id.ps_header_layout);
                mApps.getPrivateProfileManager().bindPrivateSpaceHeaderViewElements(psHeaderLayout);
                AdapterItem adapterItem = mApps.getAdapterItems().get(position);
                int roundRegions = ROUND_TOP_LEFT | ROUND_TOP_RIGHT;
                if (mApps.getPrivateProfileManager().getCurrentState() == STATE_DISABLED) {
                    roundRegions |= (ROUND_BOTTOM_LEFT | ROUND_BOTTOM_RIGHT);
                }
                adapterItem.decorationInfo =
                        new SectionDecorationInfo(mActivityContext, roundRegions);
                break;
            case VIEW_TYPE_PRIVATE_SPACE_SYS_APPS_DIVIDER:
                adapterItem = mApps.getAdapterItems().get(position);
                adapterItem.decorationInfo =
                        mApps.getPrivateProfileManager().getCurrentState() == STATE_DISABLED ? null
                                : new SectionDecorationInfo(mActivityContext, ROUND_NOTHING);
                break;
            case VIEW_TYPE_BOTTOM_VIEW_TO_SCROLL_TO:
            case VIEW_TYPE_ALL_APPS_DIVIDER:
            case VIEW_TYPE_WORK_DISABLED_CARD:
                // nothing to do
                break;
            case VIEW_TYPE_WORK_EDU_CARD:
                ((WorkEduCard) holder.itemView).setPosition(position);
                break;
            case VIEW_TYPE_FOLDER:
                // LC: Caddy/Folder in allapps 86b2b025a4f23a068818274020f37ad6d5268363
                FolderInfo folderInfo = mApps.getAdapterItems().get(position).folderInfo;
                ViewGroup container = (ViewGroup) holder.itemView;
                container.removeAllViews();
                // LC-Note: Implement long-press support for folder type for purposes like showing popup
                FolderIcon folderIcon = FolderIcon.inflateFolderAndIcon(
                        R.layout.all_apps_folder_icon, mActivityContext, container, folderInfo);
                if (folderInfo.id >= 0
                        && PrimeFolderLongPressHelper.shouldHandle(folderIcon)) {
                    PrimeFolderLongPressHelper.registerDefaultDrawerFolderIcon(folderIcon);
                }
                PrimeDrawerFolderVisualOverrides folderOverrides =
                        PrimeFolderLongPressHelper.getVisualOverrides(mActivityContext, folderInfo);
                if (folderOverrides != null && folderOverrides.getClosedLabelColor() != null) {
                    folderIcon.getFolderName().setTextColor(folderOverrides.getClosedLabelColor());
                } else {
                    PrimeDrawerVisualOverrides folderTabOverrides =
                            getPrimeTabVisualOverrides();
                    if (folderTabOverrides != null && folderTabOverrides.getDrawerTextColor() != null) {
                        folderIcon.getFolderName().setTextColor(folderTabOverrides.getDrawerTextColor());
                    }
                }
                PrimeDrawerVisualOverrides labelOverrides = getPrimeTabVisualOverrides();
                boolean twoLines = labelOverrides != null && labelOverrides.getTwoLineLabels() != null
                        ? labelOverrides.getTwoLineLabels()
                        : mActivityContext.getDeviceProfile().inv.enableTwoLinesInAllApps;
                folderIcon.setPrimeDrawerLabelLines(twoLines);
                folderIcon.setOnLongClickListener(mOnIconLongClickListener);
                container.addView(folderIcon);
                applyPrimeTabCellHeight(container);
                break;
            default:
                if (mAdapterProvider.isViewSupported(holder.getItemViewType())) {
                    mAdapterProvider.onBindView(holder, position);
                }
        }
    }

    private PrimeDrawerVisualOverrides getPrimeTabVisualOverrides() {
        if (mPrimePreparedVisualOverrides != null) {
            return mPrimePreparedVisualOverrides;
        }
        PrimeDrawerTabsRepository repository = new PrimeDrawerTabsRepository(mActivityContext);
        if (mApps instanceof LawnchairAlphabeticalAppsList) {
            String tabId = ((LawnchairAlphabeticalAppsList<?>) mApps).getPrimeEffectiveTabId();
            return repository.getTabVisualOverrides(tabId);
        }
        return repository.getSelectedTabVisualOverrides();
    }

    private void applyPrimeTabCellHeight(View view) {
        int defaultHeight = mActivityContext.getDeviceProfile().getAllAppsProfile().getCellHeightPx();
        PrimeDrawerVisualOverrides overrides =
                getPrimeTabVisualOverrides();
        float factor = overrides != null && overrides.getDrawerRowHeight() != null
                ? overrides.getDrawerRowHeight() : 1f;
        ViewGroup.LayoutParams layoutParams = view.getLayoutParams();
        if (layoutParams != null) {
            layoutParams.height = Math.round(defaultHeight * factor);
            view.setLayoutParams(layoutParams);
        }
    }

    /** Reapplies Prime category overrides to an already-bound All Apps icon. */
    public void reapplyPrimeTabIconOverrides(BubbleTextView icon) {
        applyPrimeTabIconOverrides(icon);
        icon.requestLayout();
        icon.invalidate();
    }

    /** Category override takes precedence; otherwise use the global app icon shape. */
    private IconShape resolvePrimeTabIconShape(BubbleTextView icon) {
        if (PreferenceManager.getInstance(mActivityContext).getDrawerTabsEnabled().get()) {
            PrimeDrawerVisualOverrides overrides = getPrimeTabVisualOverrides();
            if (overrides != null && overrides.getDrawerIconShape() != null) {
                return IconShape.Companion.fromString(
                        overrides.getDrawerIconShape(), icon.getContext());
            }
        }
        return PreferenceCacheExtensionsKt.firstCached(
                PreferenceManager2.getInstance(icon.getContext()).getIconShape());
    }

    private void applyPrimeTabIconShape(BubbleTextView icon) {
        icon.setPrimeIconShapeForNextBind(resolvePrimeTabIconShape(icon));
    }

    private void applyPrimeTabIconOverrides(BubbleTextView icon) {
        PrimeDrawerVisualOverrides overrides =
                PreferenceManager.getInstance(mActivityContext).getDrawerTabsEnabled().get()
                        ? getPrimeTabVisualOverrides() : null;
        if (overrides == null) {
            icon.setPrimeIconShape(resolvePrimeTabIconShape(icon));
            return;
        }

        if (overrides.getShowLabels() != null) {
            icon.setTextVisibility(overrides.getShowLabels());
        }
        if (overrides.getDrawerTextColor() != null) {
            icon.setTextColor(overrides.getDrawerTextColor());
        }
        if (overrides.getLabelSize() != null) {
            float defaultSize = mActivityContext.getDeviceProfile().getAllAppsProfile().getIconTextSizePx();
            icon.setTextSize(TypedValue.COMPLEX_UNIT_PX, defaultSize * overrides.getLabelSize());
        }
        if (overrides.getDrawerIconSize() != null) {
            int defaultSize = mActivityContext.getDeviceProfile().getAllAppsProfile().getIconSizePx();
            icon.setPrimeIconSize(Math.round(defaultSize * overrides.getDrawerIconSize()));
        }
        if (overrides.getTwoLineLabels() != null) {
            icon.setSingleLine(!overrides.getTwoLineLabels());
            icon.setMaxLines(overrides.getTwoLineLabels() ? 2 : 1);
        }
        IconShape shape = resolvePrimeTabIconShape(icon);
        if (mApps instanceof LawnchairAlphabeticalAppsList
                && ((LawnchairAlphabeticalAppsList<?>) mApps).isPrimePreview()) {
            icon.setPrimeIconShapeFromCacheOnly(shape);
        } else {
            icon.setPrimeIconShape(shape);
        }
    }

    @Override
    public boolean onFailedToRecycleView(ViewHolder holder) {
        // Always recycle and we will reset the view when it is bound
        return true;
    }

    @Override
    public int getItemCount() {
        return mApps.getAdapterItems().size();
    }

    @Override
    public int getItemViewType(int position) {
        AdapterItem item = mApps.getAdapterItems().get(position);
        return item.viewType;
    }

    protected static boolean isViewType(int viewType, int viewTypeMask) {
        return (viewType & viewTypeMask) != 0;
    }

}
