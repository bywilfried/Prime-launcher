/*
 * Copyright (C) 2008 The Android Open Source Project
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
 *
 * Modifications copyright 2025 Lawnchair
 */

package com.android.launcher3.folder;

import static com.android.launcher3.Flags.enableCursorHoverStates;
import static com.android.launcher3.folder.ClippedFolderIconLayoutRule.ICON_OVERLAP_FACTOR;
import static com.android.launcher3.folder.ClippedFolderIconLayoutRule.MAX_NUM_ITEMS_IN_PREVIEW;
import static com.android.launcher3.folder.FolderGridOrganizer.createFolderGridOrganizer;
import static com.android.launcher3.folder.PreviewItemManager.INITIAL_ITEM_ANIMATION_DURATION;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_FOLDER_AUTO_LABELED;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_FOLDER_AUTO_LABELING_SKIPPED_EMPTY_PRIMARY;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_FOLDER_AUTO_LABELING_SKIPPED_EMPTY_SUGGESTIONS;
import static com.android.launcher3.model.data.FolderInfo.willAcceptItemType;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.Log;
import android.util.Property;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewDebug;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.app.animation.Interpolators;
import com.android.launcher3.Alarm;
import com.android.launcher3.BubbleTextView;
import com.android.launcher3.CellLayout;
import com.android.launcher3.CheckLongPressHelper;
import com.android.launcher3.DeviceProfile;
import com.android.launcher3.DropTarget.DragObject;
import com.android.launcher3.Launcher;
import com.android.launcher3.LauncherSettings;
import com.android.launcher3.OnAlarmListener;
import com.android.launcher3.R;
import com.android.launcher3.Reorderable;
import com.android.launcher3.Utilities;
import com.android.launcher3.Workspace;
import com.android.launcher3.allapps.ActivityAllAppsContainerView;
import com.android.launcher3.celllayout.CellLayoutLayoutParams;
import com.android.launcher3.dot.FolderDotInfo;
import com.android.launcher3.dragndrop.BaseItemDragListener;
import com.android.launcher3.dragndrop.DragLayer;
import com.android.launcher3.dragndrop.DragView;
import com.android.launcher3.dragndrop.DraggableView;
import com.android.launcher3.icons.DotRenderer;
import com.android.launcher3.logger.LauncherAtom.FromState;
import com.android.launcher3.logger.LauncherAtom.ToState;
import com.android.launcher3.logging.InstanceId;
import com.android.launcher3.logging.StatsLogManager;
import com.android.launcher3.model.data.AppPairInfo;
import com.android.launcher3.model.data.FolderInfo;
import com.android.launcher3.model.data.FolderInfo.LabelState;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.WorkspaceItemFactory;
import com.android.launcher3.model.data.WorkspaceItemInfo;
import com.android.launcher3.util.MultiTranslateDelegate;
import com.android.launcher3.util.Thunk;
import com.android.launcher3.views.ActivityContext;
import com.android.launcher3.views.FloatingIconViewCompanion;
import com.android.launcher3.widget.PendingAddShortcutInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import app.lawnchair.preferences.PreferenceManager;
import app.lawnchair.prime.drawer.PrimeFolderLongPressHelper;
import app.lawnchair.prime.drawer.PrimeFolderCoverMode;
import com.android.launcher3.model.data.ItemInfoWithIcon;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import app.lawnchair.prime.drawer.PrimeDrawerFolderVisualOverrides;
import app.lawnchair.icons.shape.IconShape;

/**
 * An icon that can appear on in the workspace representing an {@link Folder}.
 */
public class FolderIcon extends FrameLayout implements FloatingIconViewCompanion,
        DraggableView, Reorderable {

    private final MultiTranslateDelegate mTranslateDelegate = new MultiTranslateDelegate(this);
    @Thunk ActivityContext mActivity;
    @Thunk Folder mFolder;
    public FolderInfo mInfo;

    private CheckLongPressHelper mLongPressHelper;
    private PrimeFolderLongPressHelper mPrimeLongPressHelper;
    private ItemInfoWithIcon mCoverItem;
    private PreviewItemDrawingParams mCoverParams;
    private float mCoverDownX;
    private float mCoverDownY;
    private boolean mCoverTracking;
    private boolean mCoverSwiped;

    static final int DROP_IN_ANIMATION_DURATION = 400;

    // Flag whether the folder should open itself when an item is dragged over is enabled.
    public static final boolean SPRING_LOADING_ENABLED = true;

    // Delay when drag enters until the folder opens, in miliseconds.
    private static final int ON_OPEN_DELAY = 800;

    @Thunk BubbleTextView mFolderName;
    private boolean mPrimeForceShowLabel;

    PreviewBackground mBackground = new PreviewBackground(getContext());
    private boolean mBackgroundIsVisible = true;

    FolderGridOrganizer mPreviewVerifier;
    ClippedFolderIconLayoutRule mPreviewLayoutRule;
    private PreviewItemManager mPreviewItemManager;
    private PreviewItemDrawingParams mTmpParams = new PreviewItemDrawingParams(0, 0, 0);
    private List<ItemInfo> mCurrentPreviewItems = new ArrayList<>();

    boolean mAnimating = false;

    private Alarm mOpenAlarm = new Alarm(Looper.getMainLooper());

    private boolean mForceHideDot;
    @ViewDebug.ExportedProperty(category = "launcher", deepExport = true)
    private final FolderDotInfo mDotInfo = new FolderDotInfo();
    private DotRenderer mDotRenderer;
    private int mPrimeDotRendererSize = -1;
    @ViewDebug.ExportedProperty(category = "launcher", deepExport = true)
    private DotRenderer.DrawParams mDotParams;
    private float mDotScale;
    private Animator mDotScaleAnim;

    private Rect mTouchArea = new Rect();

    private float mScaleForReorderBounce = 1f;

    private static final Property<FolderIcon, Float> DOT_SCALE_PROPERTY
            = new Property<FolderIcon, Float>(Float.TYPE, "dotScale") {
        @Override
        public Float get(FolderIcon folderIcon) {
            return folderIcon.mDotScale;
        }

        @Override
        public void set(FolderIcon folderIcon, Float value) {
            folderIcon.mDotScale = value;
            folderIcon.invalidate();
        }
    };

    public FolderIcon(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public FolderIcon(Context context) {
        super(context);
        init();
    }

    private void init() {
        mLongPressHelper = new CheckLongPressHelper(this, view -> mPrimeLongPressHelper.onLongClick(view));
        mPrimeLongPressHelper = new PrimeFolderLongPressHelper(this);
        mPreviewLayoutRule = new ClippedFolderIconLayoutRule();
        mPreviewItemManager = new PreviewItemManager(this);
        mDotParams = new DotRenderer.DrawParams();
    }

    public static <T extends Context & ActivityContext> FolderIcon inflateFolderAndIcon(int resId,
            T activityContext, ViewGroup group, FolderInfo folderInfo) {
        Folder folder = Folder.fromXml(activityContext);

        FolderIcon icon = inflateIcon(resId, activityContext, group, folderInfo);
        folder.setFolderIcon(icon);
        folder.bind(folderInfo);

        icon.setFolder(folder);
        return icon;
    }

    /**
     * Builds a FolderIcon to be added to the activity.
     * This method doesn't add any listeners to the FolderInfo, and hence any changes to the info
     * will not be reflected in the folder.
     */
    public static FolderIcon inflateIcon(int resId, ActivityContext activity,
            @Nullable ViewGroup group, FolderInfo folderInfo) {
        @SuppressWarnings("all") // suppress dead code warning
        final boolean error = INITIAL_ITEM_ANIMATION_DURATION >= DROP_IN_ANIMATION_DURATION;
        if (error) {
            throw new IllegalStateException("DROP_IN_ANIMATION_DURATION must be greater than " +
                    "INITIAL_ITEM_ANIMATION_DURATION, as sequencing of adding first two items " +
                    "is dependent on this");
        }

        DeviceProfile grid = activity.getDeviceProfile();
        LayoutInflater inflater = (group != null)
                ? LayoutInflater.from(group.getContext())
                : activity.getLayoutInflater();
        FolderIcon icon = (FolderIcon) inflater.inflate(resId, group, false);

        icon.setClipToPadding(false);
        icon.mFolderName = icon.findViewById(R.id.folder_icon_name);
        icon.mFolderName.setText(folderInfo.title);
        icon.mFolderName.setCompoundDrawablePadding(0);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) icon.mFolderName.getLayoutParams();
        if (folderInfo.container == ItemInfo.NO_ID) {
            lp.topMargin = grid.getAllAppsProfile().getIconSizePx() + grid.getAllAppsProfile().getIconDrawablePaddingPx();
            icon.mBackground = new PreviewBackground(activity.getDragLayer().getContext());
        } else {
            lp.topMargin = grid.iconSizePx + grid.iconDrawablePaddingPx;
        }

        icon.setTag(folderInfo);
        icon.setOnClickListener(activity.getItemOnClickListener());
        icon.mInfo = folderInfo;
        icon.mActivity = activity;
        icon.mDotRenderer = grid.mDotRendererWorkSpace;
        if (folderInfo.container != ItemInfo.NO_ID) {
            PrimeFolderLongPressHelper.registerHomeFolderIcon(icon);
        }

        icon.setContentDescription(icon.getAccessiblityTitle(folderInfo.title));
        icon.updateDotInfo();

        icon.setAccessibilityDelegate(activity.getAccessibilityDelegate());

        icon.mPreviewVerifier = createFolderGridOrganizer(activity.getDeviceProfile());
        icon.mPreviewVerifier.setFolderInfo(folderInfo);
        PrimeDrawerFolderVisualOverrides primeOverrides =
                PrimeFolderLongPressHelper.getVisualOverrides(icon.getContext(), folderInfo);
        if (primeOverrides != null) {
            if (primeOverrides.getPreviewOpacity() != null) {
                icon.mBackground.setPrimeOpacity(primeOverrides.getPreviewOpacity());
            }
            if (primeOverrides.getColor() != null) {
                icon.mBackground.setPrimeColor(primeOverrides.getColor());
            }
            if (primeOverrides.getShape() != null) {
                IconShape primeShape = IconShape.Companion.fromString(
                        primeOverrides.getShape(), icon.getContext());
                if (primeShape != null) {
                    icon.mBackground.setPrimeShape(primeShape);
                }
            }
            if (primeOverrides.getShowFolderLabel() != null) {
                boolean showFolderLabel = primeOverrides.getShowFolderLabel();
                icon.mPrimeForceShowLabel = showFolderLabel;
                icon.setTextVisible(showFolderLabel);
                icon.mFolderName.setTextVisibility(showFolderLabel);
            }
        }
        icon.updatePreviewItems(false);
        icon.refreshCoverMode();

        return icon;
    }


    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // Workspace binding can restore the default folder-label state after inflation.
        post(this::refreshPrimeVisualOverrides);
    }

    FolderInfo getFolderInfo() {
        return mInfo;
    }

    public void refreshPrimeVisualOverrides() {
        if (mInfo == null) return;
        PrimeDrawerFolderVisualOverrides overrides =
                PrimeFolderLongPressHelper.getVisualOverrides(getContext(), mInfo);
        mBackground.setPrimeOpacity(
                overrides != null && overrides.getPreviewOpacity() != null
                        ? overrides.getPreviewOpacity() : 1f);
        mBackground.setPrimeColor(
                overrides != null ? overrides.getColor() : null);
        IconShape shape = null;
        if (overrides != null && overrides.getShape() != null) {
            shape = IconShape.Companion.fromString(overrides.getShape(), getContext());
        }
        mBackground.setPrimeShape(shape);
        app.lawnchair.theme.ThemeColorRole closedLabelRole;
        if (isInAppDrawer()) {
            closedLabelRole = app.lawnchair.theme.ThemeColorRole.DRAWER_FOLDER_CLOSED_TEXT;
        } else if (mInfo.container == com.android.launcher3.LauncherSettings.Favorites.CONTAINER_HOTSEAT
                || mInfo.container == com.android.launcher3.LauncherSettings.Favorites.CONTAINER_HOTSEAT_PREDICTION) {
            closedLabelRole = app.lawnchair.theme.ThemeColorRole.DOCK_FOLDER_CLOSED_TEXT;
        } else {
            closedLabelRole = app.lawnchair.theme.ThemeColorRole.HOME_FOLDER_CLOSED_TEXT;
        }
        int labelSurface = android.graphics.Color.TRANSPARENT;
        if (closedLabelRole == app.lawnchair.theme.ThemeColorRole.DRAWER_FOLDER_CLOSED_TEXT) {
            labelSurface = app.lawnchair.theme.ThemeColors.resolveIconLabelSurface(getContext(),
                    app.lawnchair.theme.ThemeColorRole.DRAWER_ICON_TEXT);
        } else if (closedLabelRole == app.lawnchair.theme.ThemeColorRole.DOCK_FOLDER_CLOSED_TEXT) {
            labelSurface = app.lawnchair.theme.ThemeColors.resolveWorkspaceLabelSurface(getContext(),
                    app.lawnchair.theme.ThemeColorRole.DOCK_ICON_TEXT);
        } else {
            labelSurface = app.lawnchair.theme.ThemeColors.resolveWorkspaceLabelSurface(getContext(),
                    app.lawnchair.theme.ThemeColorRole.HOME_ICON_TEXT);
        }
        int labelColor = overrides != null && overrides.getClosedLabelColor() != null
                ? overrides.getClosedLabelColor()
                : app.lawnchair.theme.ThemeColors.resolveIconLabelColor(
                        getContext(), closedLabelRole, labelSurface);
        mFolderName.setTextColor(labelColor);
        mPrimeForceShowLabel = overrides != null
                && Boolean.TRUE.equals(overrides.getShowFolderLabel());
        if (overrides != null && overrides.getShowFolderLabel() != null) {
            boolean showFolderLabel = overrides.getShowFolderLabel();
            // FolderIcon.setTextVisible controls the actual View visibility used by Workspace.
            // BubbleTextView.setTextVisibility only changes text alpha and cannot override an
            // INVISIBLE folder label set by the global Home label preference.
            setTextVisible(showFolderLabel);
            mFolderName.setText(mInfo.title);
            if (showFolderLabel && mFolderName.getTextSize() == 0f) {
                mFolderName.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                        mActivity.getDeviceProfile().primeWorkspaceLabelTextSizePx);
                requestLayout();
            }
            mFolderName.setTextVisibility(showFolderLabel);
        }
        mPreviewItemManager.updatePreviewItems(false);
        refreshCoverMode();
        invalidate();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (mFolderName == null) return;

        // When Home labels are globally disabled, DeviceProfile can shrink the Workspace cell to
        // icon-only height. A Prime per-folder override may restore this label afterwards, so move
        // only the overflowing part back inside this FolderIcon instead of changing the grid.
        float translationY = 0f;
        if (mPrimeForceShowLabel && mInfo != null && mInfo.container != ItemInfo.NO_ID) {
            int textHeight = (int) Math.ceil(
                    mFolderName.getPaint().getFontMetrics().bottom
                            - mFolderName.getPaint().getFontMetrics().top);
            int textBottom = mFolderName.getTop() + textHeight;
            int overflow = textBottom - getHeight();
            if (overflow > 0) {
                translationY = -overflow;
            }
        }
        mFolderName.setTranslationY(translationY);
    }

    public void animateBgShadowAndStroke() {
        mBackground.fadeInBackgroundShadow();
        mBackground.animateBackgroundStroke();
    }

    public BubbleTextView getFolderName() {
        return mFolderName;
    }

    public void getPreviewBounds(Rect outBounds) {
        mPreviewItemManager.recomputePreviewDrawingParams();
        mBackground.getBounds(outBounds);
        // Prime can keep empty folders when the development option is enabled. Empty folders have
        // no reference preview drawable, so their preview background may not have been initialized
        // yet when a drawer folder is dropped on Workspace. Initialize it from the destination icon
        // geometry so DragLayer never computes a 0 / 0 drop scale.
        if (outBounds.isEmpty()
                && mInfo.getContents().isEmpty()
                && PreferenceManager.getInstance(getContext()).getPrimeShowEmptyFolders().get()) {
            mBackground.setup(getContext(), mActivity, this, getMeasuredWidth(), getPaddingTop());
            mBackground.getBounds(outBounds);
        }
        // The preview items go outside of the bounds of the background.
        Utilities.scaleRectAboutCenter(outBounds, ICON_OVERLAP_FACTOR);
    }

    public float getBackgroundStrokeWidth() {
        return mBackground.getStrokeWidth();
    }

    public Folder getFolder() {
        return mFolder;
    }

    private void setFolder(Folder folder) {
        mFolder = folder;
    }

    private boolean willAcceptItem(ItemInfo item) {
        return (willAcceptItemType(item.itemType) && item != mInfo && !mFolder.isOpen());
    }

    public boolean acceptDrop(ItemInfo dragInfo) {
        return !mFolder.isDestroyed() && willAcceptItem(dragInfo);
    }

    public void onDragEnter(ItemInfo dragInfo) {
        if (mFolder.isDestroyed() || !willAcceptItem(dragInfo)) return;
        CellLayoutLayoutParams lp = (CellLayoutLayoutParams) getLayoutParams();
        CellLayout cl = (CellLayout) getParent().getParent();

        mBackground.animateToAccept(cl, lp.getCellX(), lp.getCellY());
        mOpenAlarm.setOnAlarmListener(mOnOpenListener);
        if (SPRING_LOADING_ENABLED &&
                ((dragInfo instanceof WorkspaceItemFactory)
                        || (dragInfo instanceof PendingAddShortcutInfo)
                        || Folder.willAccept(dragInfo))) {
            mOpenAlarm.setAlarm(ON_OPEN_DELAY);
        }
    }

    OnAlarmListener mOnOpenListener = new OnAlarmListener() {
        public void onAlarm(Alarm alarm) {
            mFolder.beginExternalDrag();
        }
    };

    public Drawable prepareCreateAnimation(final View destView) {
        return mPreviewItemManager.prepareCreateAnimation(destView);
    }

    public void performCreateAnimation(final ItemInfo destInfo, final View destView,
            final ItemInfo srcInfo, final DragObject d, Rect dstRect,
            float scaleRelativeToDragLayer) {
        prepareCreateAnimation(destView);
        getFolder().addFolderContent(destInfo);
        // This will animate the first item from it's position as an icon into its
        // position as the first item in the preview
        startFirstItemAnimation(false /* reverse */, null);

        // This will animate the dragView (srcView) into the new folder
        onDrop(srcInfo, d, dstRect, scaleRelativeToDragLayer, 1,
                false /* itemReturnedOnFailedDrop */);
    }

    public void performDestroyAnimation(Runnable onCompleteRunnable) {
        // This will animate the final item in the preview to be full size.
        startFirstItemAnimation(true /* reverse */, onCompleteRunnable);
    }

    // LC-Note: the preview can come back empty (see the b/383526431 log in
    // FolderGridOrganizer), and createFirstItemAnimation reads its first item. Skip the
    // animation then instead of crashing, but still run the completion callback.
    private void startFirstItemAnimation(boolean reverse, Runnable onCompleteRunnable) {
        if (!mPreviewItemManager.hasPreviewItems()) {
            if (onCompleteRunnable != null) onCompleteRunnable.run();
            return;
        }
        mPreviewItemManager.createFirstItemAnimation(reverse, onCompleteRunnable).start();
    }

    public void onDragExit() {
        mBackground.animateToRest();
        mOpenAlarm.cancelAlarm();
    }

    private void onDrop(final ItemInfo item, DragObject d, Rect finalRect,
            float scaleRelativeToDragLayer, int index, boolean itemReturnedOnFailedDrop) {
        item.cellX = -1;
        item.cellY = -1;
        DragView animateView = d.dragView;
        // Typically, the animateView corresponds to the DragView; however, if this is being done
        // after a configuration activity (ie. for a Shortcut being dragged from AllApps) we
        // will not have a view to animate
        if (animateView != null && mActivity instanceof Launcher) {
            final Launcher launcher = (Launcher) mActivity;
            DragLayer dragLayer = launcher.getDragLayer();
            Rect to = finalRect;
            if (to == null && !isInAppDrawer()) {
                to = new Rect();
                Workspace<?> workspace = launcher.getWorkspace();
                // Set cellLayout and this to it's final state to compute final animation locations
                workspace.setFinalTransitionTransform();
                float scaleX = getScaleX();
                float scaleY = getScaleY();
                setScaleX(1.0f);
                setScaleY(1.0f);
                scaleRelativeToDragLayer = dragLayer.getDescendantRectRelativeToSelf(this, to);
                // Finished computing final animation locations, restore current state
                setScaleX(scaleX);
                setScaleY(scaleY);
                workspace.resetTransitionTransform();
            }

            int numItemsInPreview = Math.min(MAX_NUM_ITEMS_IN_PREVIEW, index + 1);
            boolean itemAdded = false;
            if (itemReturnedOnFailedDrop || index >= MAX_NUM_ITEMS_IN_PREVIEW) {
                List<ItemInfo> oldPreviewItems = new ArrayList<>(mCurrentPreviewItems);
                getFolder().addFolderContent(item, index, false);
                mCurrentPreviewItems.clear();
                mCurrentPreviewItems.addAll(getPreviewItemsOnPage(0));

                if (!oldPreviewItems.equals(mCurrentPreviewItems)) {
                    int newIndex = mCurrentPreviewItems.indexOf(item);
                    if (newIndex >= 0) {
                        // If the item dropped is going to be in the preview, we update the
                        // index here to reflect its position in the preview.
                        index = newIndex;
                    }

                    mPreviewItemManager.hidePreviewItem(index, true);
                    mPreviewItemManager.onDrop(oldPreviewItems, mCurrentPreviewItems, item);
                    itemAdded = true;
                } else {
                    getFolder().removeFolderContent(false, item);
                }
            }

            if (!itemAdded) {
                getFolder().addFolderContent(item, index, true);
            }

            int[] center = new int[2];
            float scale = getLocalCenterForIndex(index, numItemsInPreview, center);
            center[0] = Math.round(scaleRelativeToDragLayer * center[0]);
            center[1] = Math.round(scaleRelativeToDragLayer * center[1]);

            // Lawnchair-TODO: if to is null we skip immediately to place the item. destination can be null (or nowhere)
            if (to != null) {
                to.offset(center[0] - animateView.getMeasuredWidth() / 2,
                        center[1] - animateView.getMeasuredHeight() / 2);

                float finalAlpha = index < MAX_NUM_ITEMS_IN_PREVIEW ? 1f : 0f;

                float finalScale = scale * scaleRelativeToDragLayer;

                // Account for potentially different icon sizes with non-default grid settings
                if (d.dragSource instanceof ActivityAllAppsContainerView) {
                    DeviceProfile grid = mActivity.getDeviceProfile();
                    float containerScale = (1f * grid.iconSizePx
                            / grid.getAllAppsProfile().getIconSizePx());
                    finalScale *= containerScale;
                }

                final int finalIndex = index;
                dragLayer.animateView(animateView, to, finalAlpha,
                        finalScale, finalScale, DROP_IN_ANIMATION_DURATION,
                        Interpolators.DECELERATE_2,
                        () -> {
                            mPreviewItemManager.hidePreviewItem(finalIndex, false);
                            mFolder.showItem(item);
                        },
                        DragLayer.ANIMATION_END_DISAPPEAR, null);

                mFolder.hideItem(item);

                if (!itemAdded) mPreviewItemManager.hidePreviewItem(index, true);
            }
            d.folderNameSuggestionLoader.getSuggestedFolderName(mInfo.getAppContents(),
                    folderNameInfos -> postDelayed(() -> {
                        setLabelSuggestion(folderNameInfos, d.logInstanceId);
                        invalidate();
                    }, DROP_IN_ANIMATION_DURATION));

        } else {
            getFolder().addFolderContent(item);
        }
    }
    
    public boolean isInAppDrawer() {
        return mInfo.container == ItemInfo.NO_ID;
    }

    /**
     * Set the suggested folder name.
     */
    public void setLabelSuggestion(FolderNameInfos nameInfos, InstanceId instanceId) {
        if (!mInfo.getLabelState().equals(LabelState.UNLABELED)) {
            return;
        }
        if (nameInfos == null || !nameInfos.hasSuggestions()) {
            StatsLogManager.newInstance(getContext()).logger()
                    .withInstanceId(instanceId)
                    .withItemInfo(mInfo)
                    .log(LAUNCHER_FOLDER_AUTO_LABELING_SKIPPED_EMPTY_SUGGESTIONS);
            return;
        }
        if (!nameInfos.hasPrimary()) {
            StatsLogManager.newInstance(getContext()).logger()
                    .withInstanceId(instanceId)
                    .withItemInfo(mInfo)
                    .log(LAUNCHER_FOLDER_AUTO_LABELING_SKIPPED_EMPTY_PRIMARY);
            return;
        }
        CharSequence newTitle = nameInfos.getLabels()[0];
        FromState fromState = mInfo.getFromLabelState();

        mInfo.setTitle(newTitle, mActivity.getModelWriter());
        onTitleChanged(mInfo.title);
        mFolder.getFolderName().setText(mInfo.title);

        // Logging for folder creation flow
        StatsLogManager.newInstance(getContext()).logger()
                .withInstanceId(instanceId)
                .withItemInfo(mInfo)
                .withFromState(fromState)
                .withToState(ToState.TO_SUGGESTION0)
                // When LAUNCHER_FOLDER_LABEL_UPDATED event.edit_text does not have delimiter,
                // event is assumed to be folder creation on the server side.
                .withEditText(newTitle.toString())
                .log(LAUNCHER_FOLDER_AUTO_LABELED);
    }


    public void onDrop(DragObject d, boolean itemReturnedOnFailedDrop) {
        ItemInfo item;
        if (d.dragInfo instanceof WorkspaceItemFactory) {
            // Came from all apps -- make a copy
            item = ((WorkspaceItemFactory) d.dragInfo).makeWorkspaceItem(getContext());
        } else if (d.dragSource instanceof BaseItemDragListener){
            // Came from a different window -- make a copy
            if (d.dragInfo instanceof AppPairInfo) {
                // dragged item is app pair
                item = new AppPairInfo((AppPairInfo) d.dragInfo);
            } else {
                // dragged item is WorkspaceItemInfo
                item = new WorkspaceItemInfo((WorkspaceItemInfo) d.dragInfo);
            }
        } else {
            item = d.dragInfo;
        }
        mFolder.notifyDrop();
        onDrop(item, d, null, 1.0f,
                itemReturnedOnFailedDrop ? item.rank : mInfo.getContents().size(),
                itemReturnedOnFailedDrop
        );
    }

    /** Keep the notification dot up to date with the sum of all the content's dots. */
    public void updateDotInfo() {
        boolean hadDot = mDotInfo.hasDot();
        mDotInfo.reset();
        for (ItemInfo si : mInfo.getContents()) {
            mDotInfo.addDotInfo(mActivity.getDotInfoForItem(si));
        }
        boolean isDotted = mDotInfo.hasDot();
        float newDotScale = isDotted ? 1f : 0f;
        // Animate when a dot is first added or when it is removed.
        if ((hadDot ^ isDotted) && isShown()) {
            animateDotScale(newDotScale);
        } else {
            cancelDotScaleAnim();
            mDotScale = newDotScale;
            invalidate();
        }
    }

    public ClippedFolderIconLayoutRule getLayoutRule() {
        return mPreviewLayoutRule;
    }

    @Override
    public void setForceHideDot(boolean forceHideDot) {
        if (mForceHideDot == forceHideDot) {
            return;
        }
        mForceHideDot = forceHideDot;

        if (forceHideDot) {
            invalidate();
        } else if (hasDot()) {
            animateDotScale(0, 1);
        }
    }

    private void cancelDotScaleAnim() {
        if (mDotScaleAnim != null) {
            mDotScaleAnim.cancel();
        }
    }

    public void animateDotScale(float... dotScales) {
        cancelDotScaleAnim();
        mDotScaleAnim = ObjectAnimator.ofFloat(this, DOT_SCALE_PROPERTY, dotScales);
        mDotScaleAnim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                mDotScaleAnim = null;
            }
        });
        mDotScaleAnim.start();
    }

    public boolean hasDot() {
        return mDotInfo != null && mDotInfo.hasDot();
    }

    private float getLocalCenterForIndex(int index, int curNumItems, int[] center) {
        mTmpParams = mPreviewItemManager.computePreviewItemDrawingParams(
                Math.min(MAX_NUM_ITEMS_IN_PREVIEW, index), curNumItems, mTmpParams);

        mTmpParams.transX += mBackground.basePreviewOffsetX;
        mTmpParams.transY += mBackground.basePreviewOffsetY;

        float intrinsicIconSize = mPreviewItemManager.getIntrinsicIconSize();
        float offsetX = mTmpParams.transX + (mTmpParams.scale * intrinsicIconSize) / 2;
        float offsetY = mTmpParams.transY + (mTmpParams.scale * intrinsicIconSize) / 2;

        center[0] = Math.round(offsetX);
        center[1] = Math.round(offsetY);
        return mTmpParams.scale;
    }

    public void setFolderBackground(PreviewBackground bg) {
        mBackground = bg;
        mBackground.setInvalidateDelegate(this);
    }

    @Override
    public void setIconVisible(boolean visible) {
        mBackgroundIsVisible = visible;
        invalidate();
    }

    public boolean getIconVisible() {
        return mBackgroundIsVisible;
    }

    public PreviewBackground getFolderBackground() {
        return mBackground;
    }

    public PreviewItemManager getPreviewItemManager() {
        return mPreviewItemManager;
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);

        if (!mBackgroundIsVisible) return;

        mPreviewItemManager.recomputePreviewDrawingParams();

        if (mCoverParams != null && mCoverParams.drawable != null
                && !mAnimating && !mBackground.drawingDelegated()) {
            Rect bounds = new Rect();
            mBackground.getBounds(bounds);
            Drawable drawable = mCoverParams.drawable;
            int side = Math.max(1, drawable.getBounds().width());
            // Use the effective folder preview/child size, including the independent dock or
            // drawer sizing and Prime's existing fitted icon renderer.
            int left = bounds.centerX() - side / 2;
            int top = bounds.centerY() - side / 2;
            drawable.setBounds(left, top, left + side, top + side);
            drawable.draw(canvas);
            drawDot(canvas);
            return;
        }

        if (!mBackground.drawingDelegated()) {
            mBackground.drawBackground(canvas);
        }

        if (mCurrentPreviewItems.isEmpty() && !mAnimating) return;

        mPreviewItemManager.draw(canvas);

        if (!mBackground.drawingDelegated()) {
            mBackground.drawBackgroundStroke(canvas);
        }

        drawDot(canvas);
    }

    public void drawDot(Canvas canvas) {
        if (!mForceHideDot && ((mDotInfo != null && mDotInfo.hasDot()) || mDotScale > 0)) {
            Rect iconBounds = mDotParams.iconBounds;
            // Use the actual folder preview bounds (Home, Dock or drawer), not Home icon size.
            mBackground.getBounds(iconBounds);
            int previewSize = Math.max(1, Math.min(iconBounds.width(), iconBounds.height()));
            if (mPrimeDotRendererSize != previewSize) {
                DeviceProfile dp = mActivity.getDeviceProfile();
                mDotRenderer = dp.createPrimeSizedDotRenderer(previewSize,
                        dp.getPrimeDotColor(), dp.getPrimeDotCountColor());
                mPrimeDotRendererSize = previewSize;
            }

            // If we are animating to the accepting state, animate the dot out.
            mDotParams.scale = Math.max(0, mDotScale - mBackground.getAcceptScaleProgress());
            mDotParams.dotColor = mBackground.getDotColor();
            mDotRenderer.draw(canvas, mDotParams);
        }
    }

    private boolean mPrimeDrawerLabel;

    public void setPrimeDrawerLabelLines(boolean twoLines) {
        mPrimeDrawerLabel = true;
        mFolderName.setPrimeDrawerFolderLabelLines(twoLines);
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        boolean shouldCenterIcon = mPrimeDrawerLabel || mActivity.getDeviceProfile().iconCenterVertically;
        if (shouldCenterIcon) {
            int iconSize = mPrimeDrawerLabel
                    ? mActivity.getDeviceProfile().getAllAppsProfile().getIconSizePx()
                    : mActivity.getDeviceProfile().iconSizePx;
            Paint.FontMetrics fm = mFolderName.getPaint().getFontMetrics();
            int drawablePadding = mPrimeDrawerLabel
                    ? mActivity.getDeviceProfile().getAllAppsProfile().getIconDrawablePaddingPx()
                    : mFolderName.getCompoundDrawablePadding();
            int cellHeightPx = iconSize + drawablePadding
                    + (int) Math.ceil(fm.bottom - fm.top) * (mPrimeDrawerLabel ? mFolderName.getCellSpecMaxTextLineCount() : 1);
            int topPadding = (MeasureSpec.getSize(heightMeasureSpec) - cellHeightPx) / 2;
            setPadding(getPaddingLeft(), mPrimeDrawerLabel ? Math.max(0, topPadding) : topPadding,
                    getPaddingRight(), getPaddingBottom());
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);

        // When Home labels are globally disabled, DeviceProfile sizes the Workspace cell without
        // label space. A Prime override can still explicitly show this folder label, so keep its
        // restored text line inside the measured FolderIcon instead of letting it be clipped below.
        PrimeDrawerFolderVisualOverrides overrides = mInfo == null ? null
                : PrimeFolderLongPressHelper.getVisualOverrides(getContext(), mInfo);
        if (!mPrimeDrawerLabel && overrides != null && Boolean.TRUE.equals(overrides.getShowFolderLabel())
                && mFolderName.getTextSize() > 0f) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) mFolderName.getLayoutParams();
            Paint.FontMetrics fm = mFolderName.getPaint().getFontMetrics();
            int textHeight = (int) Math.ceil(fm.bottom - fm.top);
            int maxTopMargin = Math.max(0, getMeasuredHeight() - textHeight);
            int desiredTopMargin = Math.min(
                    mActivity.getDeviceProfile().iconSizePx
                            + mActivity.getDeviceProfile().iconDrawablePaddingPx,
                    maxTopMargin);
            if (lp.topMargin != desiredTopMargin) {
                lp.topMargin = desiredTopMargin;
            }
        }
    }

    /** Sets the visibility of the icon's title text */
    public void setTextVisible(boolean visible) {
        boolean resolvedVisible = visible;
        if (mInfo != null) {
            PrimeDrawerFolderVisualOverrides overrides =
                    PrimeFolderLongPressHelper.getVisualOverrides(getContext(), mInfo);
            if (overrides != null && overrides.getShowFolderLabel() != null) {
                // An explicit per-folder setting is authoritative over the Workspace-wide
                // label preference, including later Workspace rebinding calls.
                resolvedVisible = overrides.getShowFolderLabel();
            }
        }
        mFolderName.setVisibility(resolvedVisible ? VISIBLE : INVISIBLE);
    }

    public boolean getTextVisible() {
        return mFolderName.getVisibility() == VISIBLE;
    }

    /**
     * Returns the list of items which should be visible in the preview
     */
    public List<ItemInfo> getPreviewItemsOnPage(int page) {
        return mPreviewVerifier.setFolderInfo(mInfo).previewItemsForPage(page, mInfo.getContents());
    }

    @Override
    protected boolean verifyDrawable(@NonNull Drawable who) {
        return mPreviewItemManager.verifyDrawable(who)
                || (mCoverParams != null && mCoverParams.drawable == who)
                || super.verifyDrawable(who);
    }

    private void updatePreviewItems(boolean animate) {
        mPreviewItemManager.updatePreviewItems(animate);
        mCurrentPreviewItems.clear();
        mCurrentPreviewItems.addAll(getPreviewItemsOnPage(0));
    }

    /**
     * Updates the preview items which match the provided condition
     */
    public void updatePreviewItems(Predicate<ItemInfo> itemCheck) {
        mPreviewItemManager.updatePreviewItems(itemCheck);
        if (mCoverItem != null && itemCheck.test(mCoverItem)) refreshCoverMode();
    }

    public void onItemsChanged(boolean animate) {
        updatePreviewItems(false);
        updateDotInfo();
        setContentDescription(getAccessiblityTitle(mInfo.title));
        updatePreviewItems(animate);
        refreshCoverMode();
        invalidate();
        requestLayout();
    }

    private void refreshCoverMode() {
        if (mCoverParams != null) {
            if (mCoverParams.drawable != null) mCoverParams.drawable.setCallback(null);
            mCoverParams.item = null; // Reject late async icon refreshes for an old cover.
            mCoverParams = null;
        }
        mCoverItem = PrimeFolderCoverMode.resolve(this);
        if (mCoverItem != null) {
            mCoverParams = new PreviewItemDrawingParams(0, 0, 1);
            // Share the regular folder preview pipeline, including Smart Icon and child shape.
            mPreviewItemManager.setDrawable(mCoverParams, mCoverItem);
        }
        invalidate();
    }

    public ItemInfoWithIcon getCoverItem() {
        return mCoverItem;
    }

    public boolean hasConfiguredVerticalIconSwipeGesture() {
        return mCoverItem != null;
    }

    public boolean openCoverFolder() {
        if (mFolder == null || mFolder.isOpen() || mFolder.isDestroyed()) return false;
        mFolder.animateOpen();
        StatsLogManager.newInstance(getContext()).logger().withItemInfo(mInfo)
                .log(StatsLogManager.LauncherEvent.LAUNCHER_FOLDER_OPEN);
        return true;
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (hasConfiguredVerticalIconSwipeGesture()) {
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                    R.id.prime_action_open_cover_folder,
                    getContext().getString(R.string.prime_folder_cover_open)));
        }
    }

    @Override
    public boolean performAccessibilityAction(int action, android.os.Bundle arguments) {
        if (action == R.id.prime_action_open_cover_folder) return openCoverFolder();
        return super.performAccessibilityAction(action, arguments);
    }

    public void onTitleChanged(CharSequence title) {
        mFolderName.setText(title);
        setContentDescription(getAccessiblityTitle(title));
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN
                && shouldIgnoreTouchDown(event.getX(), event.getY())) {
            return false;
        }

        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            mCoverTracking = hasConfiguredVerticalIconSwipeGesture();
            mCoverSwiped = false;
            mCoverDownX = event.getX();
            mCoverDownY = event.getY();
            // The drawer RecyclerView otherwise consumes upward swipes before a cover sees them.
            // Release immediately on non-cover directions or when the long press turns into drag.
            if (mCoverTracking && isInAppDrawer() && getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
        }
        if (mCoverTracking && action == MotionEvent.ACTION_MOVE
                && !mPrimeLongPressHelper.isLongPressActive()) {
            float dx = event.getX() - mCoverDownX;
            float dy = event.getY() - mCoverDownY;
            int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop() * 2;
            if (!mCoverSwiped && -dy > slop && -dy > Math.abs(dx)) {
                mCoverSwiped = true;
                cancelLongPress();
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.onTouchEvent(cancel);
                mLongPressHelper.onTouchEvent(cancel);
                mPrimeLongPressHelper.onTouchEvent(cancel);
                cancel.recycle();
                setPressed(false);
            } else if (!mCoverSwiped && (dy > slop || Math.abs(dx) > slop)) {
                mCoverTracking = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
            }
        }
        if (mCoverSwiped) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                mCoverSwiped = false;
                mCoverTracking = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                if (action == MotionEvent.ACTION_UP) openCoverFolder();
            }
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (mCoverTracking && !mPrimeLongPressHelper.isLongPressActive() && getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(false);
            }
            mCoverTracking = false;
        }

        // Call the superclass onTouchEvent first, because sometimes it changes the state to
        // isPressed() on an ACTION_UP
        super.onTouchEvent(event);
        mLongPressHelper.onTouchEvent(event);
        mPrimeLongPressHelper.onTouchEvent(event);
        // Keep receiving the rest of the events
        return true;
    }

    /**
     * Returns true if the touch down at the provided position be ignored
     */
    protected boolean shouldIgnoreTouchDown(float x, float y) {
        mTouchArea.set(getPaddingLeft(), getPaddingTop(), getWidth() - getPaddingRight(),
                getHeight() - getPaddingBottom());
        return !mTouchArea.contains((int) x, (int) y);
    }

    @Override
    public void cancelLongPress() {
        super.cancelLongPress();
        mLongPressHelper.cancelLongPress();
    }

    private boolean isInHotseat() {
        return mInfo.container == LauncherSettings.Favorites.CONTAINER_HOTSEAT;
    }

    public void clearLeaveBehindIfExists() {
        if (isInAppDrawer()) return;
        if (getParent() instanceof FolderIconParent) {
            ((FolderIconParent) getParent()).clearFolderLeaveBehind(this);
        }
    }

    public void drawLeaveBehindIfExists() {
        if (isInAppDrawer()) return;
        if (getParent() instanceof FolderIconParent) {
            ((FolderIconParent) getParent()).drawFolderLeaveBehindForIcon(this);
        }
    }

    public void onFolderClose(int currentPage) {
        mPreviewItemManager.onFolderClose(currentPage);
    }

    @Override
    public MultiTranslateDelegate getTranslateDelegate() {
        return mTranslateDelegate;
    }

    @Override
    public void setReorderBounceScale(float scale) {
        mScaleForReorderBounce = scale;
        super.setScaleX(scale);
        super.setScaleY(scale);
    }

    @Override
    public float getReorderBounceScale() {
        return mScaleForReorderBounce;
    }

    @Override
    public int getViewType() {
        return DRAGGABLE_ICON;
    }

    @Override
    public void getWorkspaceVisualDragBounds(Rect bounds) {
        getPreviewBounds(bounds);
    }

    /**
     * Returns a formatted accessibility title for folder
     */
    public String getAccessiblityTitle(CharSequence title) {
        if (title == null) {
            // Avoids "Talkback -> Folder: null" announcement.
            title = getContext().getString(R.string.unnamed_folder);
        }
        int size = mInfo.getContents().size();
        if (size < MAX_NUM_ITEMS_IN_PREVIEW) {
            return getContext().getString(R.string.folder_name_format_exact, title, size);
        } else {
            return getContext().getString(R.string.folder_name_format_overflow, title,
                    MAX_NUM_ITEMS_IN_PREVIEW);
        }
    }

    @Override
    public void onHoverChanged(boolean hovered) {
        super.onHoverChanged(hovered);
        if (enableCursorHoverStates()) {
            mBackground.setHovered(hovered);
        }
    }

    /**
     * Interface that provides callbacks to a parent ViewGroup that hosts this FolderIcon.
     */
    public interface FolderIconParent {
        /**
         * Tells the FolderIconParent to draw a "leave-behind" when the Folder is open and leaving a
         * gap where the FolderIcon would be when the Folder is closed.
         */
        void drawFolderLeaveBehindForIcon(FolderIcon child);
        /**
         * Tells the FolderIconParent to stop drawing the "leave-behind" as the Folder is closed.
         */
        void clearFolderLeaveBehind(FolderIcon child);
    }
}
