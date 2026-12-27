/*
 * Copyright (C) 2018 The Android Open Source Project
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
package com.android.launcher3.touch;

import static android.view.View.INVISIBLE;
import static android.view.View.VISIBLE;

import static com.android.launcher3.LauncherState.ALL_APPS;
import static com.android.launcher3.LauncherState.EDIT_MODE;
import static com.android.launcher3.LauncherState.NORMAL;
import static com.android.launcher3.LauncherState.OVERVIEW;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_ALLAPPS_ITEM_LONG_PRESSED;

import app.lawnchair.blur.GlassSurface;
import app.lawnchair.theme.blur.BlurTokens;
import app.lawnchair.theme.ThemeColors;
import app.lawnchair.theme.ThemeColorRole;
import app.lawnchair.theme.ThemeProfile;
import app.lawnchair.theme.ThemeAppearanceModeKt;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.view.MotionEvent;

import com.android.launcher3.AbstractFloatingView;
import com.android.launcher3.AppWidgetResizeFrame;
import com.android.launcher3.views.BaseDragLayer;
import com.android.launcher3.R;
import com.android.launcher3.LauncherConstants.ActivityCodes;
import com.android.launcher3.util.PendingRequestArgs;
import com.android.launcher3.model.data.LauncherAppWidgetInfo;
import android.graphics.Rect;
import android.view.View;
import android.view.View.OnLongClickListener;

import com.android.launcher3.DragSource;
import com.android.launcher3.DropTarget;
import com.android.launcher3.Launcher;
import com.android.launcher3.celllayout.CellInfo;
import com.android.launcher3.config.FeatureFlags;
import com.android.launcher3.dragndrop.DragController;
import com.android.launcher3.dragndrop.DragOptions;
import com.android.launcher3.folder.Folder;
import com.android.launcher3.logging.StatsLogManager.StatsLogger;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.PrivateSpaceInstallAppButtonInfo;
import com.android.launcher3.popup.PrimePopupStyle;
import com.android.launcher3.shortcuts.DeepShortcutView;
import com.android.launcher3.testing.TestLogging;
import com.android.launcher3.testing.shared.TestProtocol;
import com.android.launcher3.views.BubbleTextHolder;
import com.android.launcher3.widget.LauncherAppWidgetHostView;
import com.android.launcher3.widget.NavigableAppWidgetHostView;
import com.android.launcher3.widget.PendingItemDragHelper;
import com.android.launcher3.widget.WidgetCell;
import com.android.launcher3.widget.WidgetImageView;

/**
 * Class to handle long-clicks on workspace items and start drag as a result.
 */
public class ItemLongClickListener {

    public static final OnLongClickListener INSTANCE_WORKSPACE =
            ItemLongClickListener::onWorkspaceItemLongClick;

    public static final OnLongClickListener INSTANCE_ALL_APPS =
            ItemLongClickListener::onAllAppsItemLongClick;

    private static boolean onWorkspaceItemLongClick(View v) {
        if (v instanceof LauncherAppWidgetHostView) {
            TestLogging.recordEvent(TestProtocol.SEQUENCE_MAIN, "Widgets.onLongClick");
        } else {
            TestLogging.recordEvent(TestProtocol.SEQUENCE_MAIN, "onWorkspaceItemLongClick");
        }
        Launcher launcher = Launcher.getLauncher(v.getContext());
        if (!canStartDrag(launcher)) return false;
        if (!launcher.isInState(NORMAL)
                && !launcher.isInState(OVERVIEW)
                && !launcher.isInState(EDIT_MODE)) {
            return false;
        }
        if (!(v.getTag() instanceof ItemInfo)) return false;

        launcher.setWaitingForResult(null);
        if (v instanceof LauncherAppWidgetHostView
                && v.getTag() instanceof LauncherAppWidgetInfo) {
            // Match workspace icons: start the native drag while the pointer is down.
            beginDrag(v, launcher, (ItemInfo) v.getTag(), new DragOptions());
            return true;
        }
        beginDrag(v, launcher, (ItemInfo) v.getTag(), new DragOptions());
        return true;
    }

    /** Contextual widget actions, with small illustrative icons. */
    public static Runnable showPrimeWidgetMenu(LauncherAppWidgetHostView widget,
            Launcher launcher, LauncherAppWidgetInfo info) {
        // The fallback captures views in the launcher window, not a separate PopupWindow.
        // Leave the original menu path unchanged when glass is disabled.
        final boolean glass = BlurTokens.isGlass(launcher, GlassSurface.POPUPS);
        final PopupWindow popup = glass ? null : new PopupWindow(launcher);
        final PrimeWidgetGlassMenu glassMenu = glass ? new PrimeWidgetGlassMenu(launcher) : null;
        final Runnable dismiss = glass ? () -> glassMenu.close(false) : popup::dismiss;
        LinearLayout column = glass ? glassMenu : new LinearLayout(launcher);
        column.setOrientation(LinearLayout.VERTICAL);
        float density = launcher.getResources().getDisplayMetrics().density;
        final ThemeProfile profile = ThemeProfile.Companion.current(launcher);
        final app.lawnchair.theme.ThemeVariant variant =
                ThemeAppearanceModeKt.effectiveThemeVariant(launcher);
        final int backgroundColor = ThemeColors.INSTANCE.resolve(launcher, profile,
                ThemeColorRole.HOME_POPUP_BACKGROUND, variant);
        final int textColor = ThemeColors.INSTANCE.resolve(launcher, profile,
                ThemeColorRole.HOME_POPUP_TEXT, variant);
        final int iconColor = ThemeColors.INSTANCE.resolve(launcher, profile,
                ThemeColorRole.HOME_POPUP_ICON, variant);
        final GradientDrawable background = PrimePopupStyle.createSurface(launcher, backgroundColor);
        final LayoutInflater inflater = LayoutInflater.from(launcher);

        // Reuse Prime's existing edit icon; show configuration only when Android
        // declares that this particular widget can be reconfigured.
        final boolean reconfigurable = widget.getAppWidgetInfo() instanceof
                com.android.launcher3.widget.LauncherAppWidgetProviderInfo
                && ((com.android.launcher3.widget.LauncherAppWidgetProviderInfo)
                        widget.getAppWidgetInfo()).isReconfigurable();
        int[] labels = reconfigurable
                ? new int[]{R.string.action_resize, R.string.widget_padding_label,
                        R.string.force_rounded_widgets, R.string.widget_reconfigure_button_content_description}
                : new int[]{R.string.action_resize, R.string.widget_padding_label,
                        R.string.force_rounded_widgets};
        int[] icons = reconfigurable
                ? new int[]{R.drawable.ic_widget_resize_outline,
                        R.drawable.ic_widget_margins_dashed, R.drawable.ic_widget_corners,
                        R.drawable.ic_edit}
                : new int[]{R.drawable.ic_widget_resize_outline,
                        R.drawable.ic_widget_margins_dashed, R.drawable.ic_widget_corners};
        for (int i = 0; i < labels.length; i++) {
            final int action = i;
            DeepShortcutView row = (DeepShortcutView) inflater.inflate(
                    R.layout.system_shortcut, column, false);
            row.getLayoutParams().width = ViewGroup.LayoutParams.MATCH_PARENT;
            row.getIconView().setBackgroundResource(icons[i]);
            row.getIconView().setBackgroundTintList(ColorStateList.valueOf(iconColor));
            // Widgets have longer action labels: use the common row layout, but allow
            // wrapping instead of clipping the configuration action in some languages.
            com.android.launcher3.BubbleTextView label = row.getBubbleText();
            label.setSingleLine(false);
            label.setMinLines(1);
            label.setMaxLines(Integer.MAX_VALUE);
            label.setEllipsize(null);
            int verticalPadding = launcher.getResources().getDimensionPixelSize(
                    R.dimen.bg_popup_item_vertical_padding);
            label.setPaddingRelative(label.getPaddingStart(), verticalPadding,
                    label.getPaddingEnd(), verticalPadding);
            label.setText(labels[i]);
            label.setTextColor(textColor);
            row.setOnClickListener(clicked -> {
                dismiss.run();
                if (action == 1) {
                    AppWidgetResizeFrame.showPrimeWidgetMarginsDialog(widget);
                } else if (action == 0) {
                    if (widget.getParent() != null
                            && widget.getParent().getParent() instanceof com.android.launcher3.CellLayout) {
                        AppWidgetResizeFrame.showForWidget(widget,
                                (com.android.launcher3.CellLayout) widget.getParent().getParent());
                    }
                } else if (action == 2) {
                    app.lawnchair.widget.PrimeWidgetAppearanceDialog.showCorners(widget);
                } else if (action == 3 && reconfigurable) {
                    launcher.setWaitingForResult(PendingRequestArgs.forWidgetInfo(
                            widget.getAppWidgetId(), null, info));
                    launcher.getAppWidgetHolder().startConfigActivity(
                            launcher, widget.getAppWidgetId(),
                            ActivityCodes.REQUEST_RECONFIGURE_APPWIDGET);
                }
            });
            column.addView(row);
        }
        // Keep one common surface with transparent press masks on individual rows.
        // Classic uses the PopupWindow background; glass draws the same shape in-window.
        PrimePopupStyle.applyActionGroup(column, Color.TRANSPARENT);
        if (glass) {
            column.setBackground(BlurTokens.wrap(launcher, GlassSurface.POPUPS,
                    background, true, false));
        } else {
            column.setElevation(0f);
        }
        final Rect visibleFrame = new Rect();
        widget.getWindowVisibleDisplayFrame(visibleFrame);
        final int edgeMargin = Math.min(launcher.getResources().getDimensionPixelSize(
                R.dimen.popup_padding_start), Math.max(0, (visibleFrame.width() - 1) / 2));
        final int menuWidth = Math.min(launcher.getResources().getDimensionPixelSize(
                R.dimen.bg_popup_item_width), Math.max(1, visibleFrame.width() - 2 * edgeMargin));
        if (!glass) {
            popup.setContentView(column);
            popup.setWidth(menuWidth);
            popup.setHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
            popup.setBackgroundDrawable(background);
            popup.setOutsideTouchable(true);
            // A focusable popup consumes Android Back and dismisses itself.
            popup.setFocusable(true);
            popup.setTouchable(true);
            popup.setElevation(launcher.getResources().getDimension(
                    R.dimen.deep_shortcuts_elevation));
        }
        // Anchor to the actual long-press point, like workspace icon menus.
        // Clamp the popup inside the visible display frame (including system bars).
        column.measure(
                View.MeasureSpec.makeMeasureSpec(menuWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        final int menuHeight = column.getMeasuredHeight();
        final int[] widgetLocation = new int[2];
        widget.getLocationOnScreen(widgetLocation);
        final float touchX = Float.isNaN(widget.getPrimeLongPressX())
                ? widget.getWidth() / 2f : widget.getPrimeLongPressX();
        final float touchY = Float.isNaN(widget.getPrimeLongPressY())
                ? widget.getHeight() / 2f : widget.getPrimeLongPressY();
        final int gap = Math.round(12 * density);
        final int anchorX = widgetLocation[0] + Math.round(touchX);
        final int anchorY = widgetLocation[1] + Math.round(touchY);
        final int x = Math.max(visibleFrame.left + edgeMargin,
                Math.min(anchorX, visibleFrame.right - edgeMargin - menuWidth));
        final int below = anchorY + gap;
        final int above = anchorY - menuHeight - gap;
        final int desiredY = below + menuHeight <= visibleFrame.bottom
                ? below : above;
        final int y = Math.max(visibleFrame.top,
                Math.min(desiredY, visibleFrame.bottom - menuHeight));
        if (glass) {
            glassMenu.showAt(x, y, menuWidth, menuHeight);
        } else {
            popup.showAtLocation(widget.getRootView(), Gravity.TOP | Gravity.LEFT, x, y);
        }
        return dismiss;
    }

    /** In-window menu, so the existing content and wallpaper blur work on Android 11 too. */
    private static final class PrimeWidgetGlassMenu extends AbstractFloatingView {
        private final Launcher mLauncher;

        PrimeWidgetGlassMenu(Launcher launcher) {
            super(launcher, null);
            mLauncher = launcher;
        }

        void showAt(int screenX, int screenY, int width, int height) {
            BaseDragLayer<?> layer = mLauncher.getDragLayer();
            int[] location = new int[2];
            layer.getLocationOnScreen(location);
            BaseDragLayer.LayoutParams params = new BaseDragLayer.LayoutParams(width, height);
            params.customPosition = true;
            params.ignoreInsets = true;
            params.x = screenX - location[0];
            params.y = screenY - location[1];
            mIsOpen = true;
            layer.addView(this, params);
        }

        @Override
        protected boolean isOfType(int type) {
            return (type & TYPE_OPTIONS_POPUP) != 0;
        }

        @Override
        public boolean onControllerInterceptTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                    && !mLauncher.getDragLayer().isEventOverView(this, event)) {
                close(false);
                return true;
            }
            return false;
        }

        @Override
        protected void handleClose(boolean animate) {
            BlurTokens.releaseBackground(this);
            if (getParent() == mLauncher.getDragLayer()) {
                mLauncher.getDragLayer().removeView(this);
            }
        }
    }

    public static void beginDrag(View v, Launcher launcher, ItemInfo info,
            DragOptions dragOptions) {
        if (info.container >= 0) {
            Folder folder = Folder.getOpen(launcher);
            if (folder != null) {
                if (!folder.getIconsInReadingOrder().contains(v)) {
                    folder.close(true);
                } else {
                    folder.startDrag(v, dragOptions);
                    return;
                }
            }
        }

        CellInfo longClickCellInfo = new CellInfo(v, info,
                launcher.getCellPosMapper().mapModelToPresenter(info));
        launcher.getWorkspace().startDrag(longClickCellInfo, dragOptions);
    }

    private static boolean onWidgetItemLongClick(WidgetCell v) {
        // Get the widget preview as the drag representation
        WidgetImageView image = v.getWidgetView();
        Launcher launcher = Launcher.getLauncher(v.getContext());
        DragSource dragSource = (target, dragObject, success) -> { };

        // If the ImageView doesn't have a drawable yet, the widget preview hasn't been loaded and
        // we abort the drag.
        if (image.getDrawable() == null && v.getAppWidgetHostViewPreview() == null) {
            return false;
        }

        PendingItemDragHelper dragHelper = new PendingItemDragHelper(v);
        // RemoteViews are being rendered in AppWidgetHostView in WidgetCell. And thus, the scale of
        // RemoteViews is equivalent to the AppWidgetHostView scale.
        dragHelper.setRemoteViewsPreview(v.getRemoteViewsPreview(), v.getAppWidgetHostViewScale());
        dragHelper.setAppWidgetHostViewPreview(v.getAppWidgetHostViewPreview());

        if (image.getDrawable() != null) {
            int[] loc = new int[2];
            launcher.getDragLayer().getLocationInDragLayer(image, loc);

            dragHelper.startDrag(image.getBitmapBounds(), image.getDrawable().getIntrinsicWidth(),
                    image.getWidth(), new Point(loc[0], loc[1]), dragSource, new DragOptions());
        } else {
            NavigableAppWidgetHostView preview = v.getAppWidgetHostViewPreview();
            int[] loc = new int[2];
            launcher.getDragLayer().getLocationInDragLayer(preview, loc);
            Rect r = new Rect();
            preview.getWorkspaceVisualDragBounds(r);
            dragHelper.startDrag(r, preview.getMeasuredWidth(), preview.getMeasuredWidth(),
                    new Point(loc[0], loc[1]), dragSource, new DragOptions());
        }
        return true;
    }

    private static boolean onAllAppsItemLongClick(View view) {
        if (view instanceof WidgetCell wc) {
            return onWidgetItemLongClick(wc);
        }
        TestLogging.recordEvent(TestProtocol.SEQUENCE_MAIN, "onAllAppsItemLongClick");
        view.cancelLongPress();
        View v = (view instanceof BubbleTextHolder)
                ? ((BubbleTextHolder) view).getBubbleText()
                : view;
        Launcher launcher = Launcher.getLauncher(v.getContext());
        if (!canStartDrag(launcher)) return false;
        // When we have exited all apps or are in transition, disregard long clicks
        if (!launcher.isInState(ALL_APPS) && !launcher.isInState(OVERVIEW)) return false;
        if (launcher.getWorkspace().isSwitchingState()) return false;

        StatsLogger logger = launcher.getStatsLogManager().logger();
        if (v.getTag() instanceof ItemInfo itemInfo) {
            if (itemInfo instanceof PrivateSpaceInstallAppButtonInfo) {
                return false;
            }
            logger.withItemInfo((ItemInfo) v.getTag());
        }
        logger.log(LAUNCHER_ALLAPPS_ITEM_LONG_PRESSED);

        // Start the drag
        final DragController dragController = launcher.getDragController();
        dragController.addDragListener(new DragController.DragListener() {
            @Override
            public void onDragStart(DropTarget.DragObject dragObject, DragOptions options) {
                v.setVisibility(INVISIBLE);
            }

            @Override
            public void onDragEnd() {
                v.setVisibility(VISIBLE);
                dragController.removeDragListener(this);
            }
        });

        launcher.getWorkspace().beginDragShared(v, launcher.getAppsView(), new DragOptions());
        return false;
    }

    public static boolean canStartDrag(Launcher launcher) {
        if (launcher == null) {
            return false;
        }
        // We prevent dragging when we are loading the workspace as it is possible to pick up a view
        // that is subsequently removed from the workspace in startBinding().
        if (launcher.isWorkspaceLocked()) return false;
        // Return early if an item is already being dragged (e.g. when long-pressing two shortcuts)
        if (launcher.getDragController().isDragging()) return false;
        // Return early if user is in the middle of selecting split-screen apps
        if (launcher.isSplitSelectionActive()) {
            return false;
        }

        return true;
    }
}
