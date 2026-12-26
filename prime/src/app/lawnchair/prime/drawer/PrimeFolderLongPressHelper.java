package app.lawnchair.prime.drawer;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import com.android.launcher3.Launcher;
import com.android.launcher3.R;
import com.android.launcher3.dragndrop.DragOptions;
import com.android.launcher3.folder.FolderIcon;
import com.android.launcher3.logging.StatsLogManager.LauncherEvent;
import com.android.launcher3.model.data.AppInfo;
import com.android.launcher3.model.data.FolderInfo;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.touch.ItemLongClickListener;
import com.android.launcher3.util.ComponentKey;
import com.android.launcher3.views.ActivityContext;
import com.android.launcher3.views.OptionsPopupView;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.lawnchair.preferences.PreferenceManager;
import app.lawnchair.ui.preferences.PreferenceActivity;
import app.lawnchair.ui.preferences.navigation.PrimeDrawerFolderAdvanced;

/** Prime folder long-press menu and drag bridge for drawer and workspace folders. */
public final class PrimeFolderLongPressHelper {
    private static final Map<FolderInfo, PrimeFolderRef> PRIME_FOLDERS = new WeakHashMap<>();
    private static final Map<Integer, WeakReference<FolderIcon>> HOME_FOLDER_ICONS = new java.util.HashMap<>();
    private static final Map<String, WeakReference<FolderIcon>> DRAWER_FOLDER_ICONS = new java.util.HashMap<>();
    private static final Map<Integer, WeakReference<FolderIcon>> DEFAULT_DRAWER_FOLDER_ICONS = new java.util.HashMap<>();
    private final FolderIcon mIcon;
    private final int mTouchSlop;
    private float mDownX;
    private float mDownY;
    private boolean mLongPressActive;
    private OptionsPopupView<?> mPopup;
    private boolean mMenuShownDuringLongPress;

    public PrimeFolderLongPressHelper(FolderIcon icon) {
        mIcon = icon;
        mTouchSlop = ViewConfiguration.get(icon.getContext()).getScaledTouchSlop();
    }

    public static void registerPrimeFolder(FolderInfo info, String tabId, String folderId) {
        synchronized (PRIME_FOLDERS) {
            PRIME_FOLDERS.put(info, new PrimeFolderRef(tabId, folderId));
        }
    }

    public static void registerDrawerFolderIcon(FolderIcon icon, String tabId, String folderId) {
        if (icon == null) return;
        synchronized (DRAWER_FOLDER_ICONS) {
            DRAWER_FOLDER_ICONS.put(tabId + ":" + folderId, new WeakReference<>(icon));
        }
    }

    public static void refreshDrawerTabFolderVisualOverrides(String tabId) {
        java.util.List<FolderIcon> icons = new java.util.ArrayList<>();
        synchronized (DRAWER_FOLDER_ICONS) {
            java.util.Iterator<java.util.Map.Entry<String, WeakReference<FolderIcon>>> iterator =
                    DRAWER_FOLDER_ICONS.entrySet().iterator();
            while (iterator.hasNext()) {
                java.util.Map.Entry<String, WeakReference<FolderIcon>> entry = iterator.next();
                FolderIcon icon = entry.getValue().get();
                if (icon == null) {
                    iterator.remove();
                } else if (entry.getKey().startsWith(tabId + ":")) {
                    icons.add(icon);
                }
            }
        }
        for (FolderIcon icon : icons) {
            icon.post(() -> {
                icon.refreshPrimeVisualOverrides();
                icon.getFolder().applyPrimeVisualOverrides();
            });
        }
    }

    public static void refreshDrawerFolderVisualOverrides(String tabId, String folderId) {
        String key = tabId + ":" + folderId;
        FolderIcon icon;
        synchronized (DRAWER_FOLDER_ICONS) {
            WeakReference<FolderIcon> reference = DRAWER_FOLDER_ICONS.get(key);
            icon = reference != null ? reference.get() : null;
            if (icon == null) DRAWER_FOLDER_ICONS.remove(key);
        }
        if (icon == null) return;
        icon.post(() -> {
            icon.refreshPrimeVisualOverrides();
            icon.getFolder().applyPrimeVisualOverrides();
        });
    }

    public static void registerDefaultDrawerFolderIcon(FolderIcon icon) {
        if (icon == null || icon.mInfo == null || icon.mInfo.id < 0) return;
        synchronized (DEFAULT_DRAWER_FOLDER_ICONS) {
            DEFAULT_DRAWER_FOLDER_ICONS.put(icon.mInfo.id, new WeakReference<>(icon));
        }
    }

    public static void refreshDefaultDrawerFolderVisualOverrides(int folderId) {
        FolderIcon icon;
        synchronized (DEFAULT_DRAWER_FOLDER_ICONS) {
            WeakReference<FolderIcon> reference = DEFAULT_DRAWER_FOLDER_ICONS.get(folderId);
            icon = reference != null ? reference.get() : null;
            if (icon == null) DEFAULT_DRAWER_FOLDER_ICONS.remove(folderId);
        }
        if (icon == null) return;
        icon.post(() -> {
            icon.refreshPrimeVisualOverrides();
            icon.getFolder().applyPrimeVisualOverrides();
        });
    }

    public static void registerHomeFolderIcon(FolderIcon icon) {
        if (icon == null || icon.mInfo == null || icon.mInfo.id < 0) return;
        synchronized (HOME_FOLDER_ICONS) {
            HOME_FOLDER_ICONS.put(icon.mInfo.id, new WeakReference<>(icon));
        }
    }

    public static void refreshHomeFolderVisualOverrides(int folderId) {
        FolderIcon icon;
        synchronized (HOME_FOLDER_ICONS) {
            WeakReference<FolderIcon> reference = HOME_FOLDER_ICONS.get(folderId);
            icon = reference != null ? reference.get() : null;
            if (icon == null) HOME_FOLDER_ICONS.remove(folderId);
        }
        if (icon == null) return;
        icon.post(() -> {
            icon.refreshPrimeVisualOverrides();
            icon.getFolder().applyPrimeVisualOverrides();
        });
    }

    /** Available while the folder icon is bound; no persistent references to a view. */
    public static java.util.List<String> getCoverCandidateKeys(int folderId, boolean drawer) {
        Map<Integer, WeakReference<FolderIcon>> icons = drawer
                ? DEFAULT_DRAWER_FOLDER_ICONS : HOME_FOLDER_ICONS;
        FolderIcon icon;
        synchronized (icons) {
            WeakReference<FolderIcon> reference = icons.get(folderId);
            icon = reference == null ? null : reference.get();
        }
        java.util.List<String> keys = new ArrayList<>();
        if (icon == null || icon.mInfo == null) return keys;
        for (ItemInfo item : icon.mInfo.getContents()) {
            if ((item instanceof AppInfo || item instanceof com.android.launcher3.model.data.WorkspaceItemInfo)
                    && item.getTargetComponent() != null) {
                keys.add(new ComponentKey(item.getTargetComponent(), item.user).toString());
            }
        }
        return keys;
    }

    public boolean isLongPressActive() { return mLongPressActive; }

    public static boolean shouldHandle(FolderIcon icon) {
        if (!icon.isInAppDrawer()) return true;
        // Tabs folders and Lawnchair's regular drawer folders share the same interaction layer.
        // Caddy's generated category folders are handled separately because they are not persistent
        // user folders and therefore cannot safely use the editor yet.
        if (getPrimeRef(icon.mInfo) != null) return true;
        return PreferenceManager.getInstance(icon.getContext()).getDrawerList().get()
                && icon.mInfo.id >= 0;
    }

    public boolean onLongClick(View view) {
        if (!shouldHandle(mIcon)) return false;
        mIcon.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        mLongPressActive = true;
        mMenuShownDuringLongPress = !isAttachedToAllApps();
        if (mMenuShownDuringLongPress) {
            // Match workspace app icons: once long press is recognized, keep Workspace gestures
            // from stealing the still-active pointer while the action menu is visible. Movement
            // past slop closes the menu and startDrag() hands ownership back to DragLayer.
            if (mIcon.getParent() != null) {
                mIcon.getParent().requestDisallowInterceptTouchEvent(true);
            }
            showMenu();
        } else {
            // Drawer folders still need to retain the gesture until we know whether this is a
            // menu press or a drag-to-workspace gesture.
            mIcon.getParent().requestDisallowInterceptTouchEvent(true);
        }
        return true;
    }

    public void onTouchEvent(MotionEvent event) {
        if (!shouldHandle(mIcon)) return;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mDownX = event.getX();
                mDownY = event.getY();
                mLongPressActive = false;
                mMenuShownDuringLongPress = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (mLongPressActive
                        && Math.hypot(event.getX() - mDownX, event.getY() - mDownY) > mTouchSlop) {
                    mLongPressActive = false;
                    if (mPopup != null) {
                        mPopup.close(false);
                        mPopup = null;
                    }
                    mMenuShownDuringLongPress = false;
                    startDrag();
                }
                break;
            case MotionEvent.ACTION_UP:
                if (mLongPressActive) {
                    mLongPressActive = false;
                    if (!mMenuShownDuringLongPress) {
                        showMenu();
                    }
                    mMenuShownDuringLongPress = false;
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                mLongPressActive = false;
                mMenuShownDuringLongPress = false;
                break;
        }
    }

    private void startDrag() {
        // Hand the gesture back to DragLayer at the exact point where Launcher takes ownership.
        // Feeding the same MotionEvent stream both through FolderIcon and DragController creates
        // competing coordinate spaces and can strand the DragView outside the screen.
        if (mIcon.getParent() != null) {
            mIcon.getParent().requestDisallowInterceptTouchEvent(false);
        }
        Launcher launcher = Launcher.getLauncher(mIcon.getContext());
        if (!ItemLongClickListener.canStartDrag(launcher)) return;
        // Projected drawer folders have container == NO_ID, but once the same FolderInfo is
        // dropped on Workspace that value is not a reliable way to choose the drag pipeline.
        // The actual parent tells us whether this icon currently lives in All Apps.
        if (isAttachedToAllApps()) {
            launcher.getWorkspace().beginDragShared(mIcon, launcher.getAppsView(), new DragOptions());
        } else {
            launcher.setWaitingForResult(null);
            ItemLongClickListener.beginDrag(mIcon, launcher, mIcon.mInfo, new DragOptions());
        }
    }

    private boolean isAttachedToAllApps() {
        android.view.ViewParent parent = mIcon.getParent();
        while (parent instanceof View) {
            if (parent instanceof com.android.launcher3.allapps.AllAppsRecyclerView) {
                return true;
            }
            parent = parent.getParent();
        }
        return false;
    }

    private void showMenu() {
        ActivityContext activity = ActivityContext.lookupContext(mIcon.getContext());
        if (activity == null) return;
        ArrayList<OptionsPopupView.OptionItem> items = new ArrayList<>();
        if (mIcon.hasConfiguredVerticalIconSwipeGesture()) {
            items.add(option(mIcon.getContext().getString(R.string.prime_folder_cover_open),
                    mIcon.getContext().getDrawable(android.R.drawable.ic_menu_view), v -> mIcon.openCoverFolder()));
        }
        items.add(option(mIcon.getContext().getString(R.string.prime_edit_folder),
                mIcon.getContext().getDrawable(android.R.drawable.ic_menu_edit), v -> {
            // A Prime drawer FolderInfo can be the source object of a drag to Workspace and can
            // therefore still carry its drawer ref. The icon's actual location is authoritative:
            // once it lives on Workspace it must be edited as an independent Home folder.
            PrimeFolderRef ref = isAttachedToAllApps() ? getPrimeRef(mIcon.mInfo) : null;
            if (isAttachedToAllApps() && ref == null && mIcon.mInfo.id >= 0) {
                PrimeFolderEditSheet.showDrawerFolder(mIcon, mIcon.mInfo.id);
            } else {
                PrimeFolderEditSheet.show(mIcon, ref == null ? null : ref.tabId,
                        ref == null ? null : ref.folderId);
            }
            return true;
        }));

        int[] location = new int[2];
        mIcon.getLocationOnScreen(location);
        RectF target = new RectF(location[0], location[1],
                location[0] + mIcon.getWidth(), location[1] + mIcon.getHeight());
        mPopup = OptionsPopupView.show(activity, target, items, false);
    }

    private OptionsPopupView.OptionItem option(String label, android.graphics.drawable.Drawable icon,
            View.OnLongClickListener action) {
        return new OptionsPopupView.OptionItem(label, icon, LauncherEvent.IGNORE, action);
    }

    private void showFolderEditDialog() {
        EditText input = new EditText(mIcon.getContext());
        input.setText(mIcon.mInfo.title);
        input.setSelectAllOnFocus(true);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);

        LinearLayout content = new LinearLayout(mIcon.getContext());
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(24);
        content.setPadding(padding, dp(8), padding, 0);
        content.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        android.widget.TextView manageApps = new android.widget.TextView(mIcon.getContext());
        manageApps.setText(R.string.prime_tab_apps);
        manageApps.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        manageApps.setPadding(dp(8), dp(20), dp(8), dp(20));
        content.addView(manageApps);

        android.widget.TextView advanced = new android.widget.TextView(mIcon.getContext());
        advanced.setText(R.string.prime_tab_advanced);
        advanced.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        advanced.setPadding(dp(8), dp(20), dp(8), dp(20));
        content.addView(advanced);

        AlertDialog dialog = new AlertDialog.Builder(mIcon.getContext())
                .setTitle(R.string.prime_edit_folder)
                .setView(content)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null)
                .create();

        manageApps.setOnClickListener(v -> {
            dialog.dismiss();
            showAppsDialog();
        });
        advanced.setOnClickListener(v -> {
            dialog.dismiss();
            PrimeFolderRef ref = getPrimeRef(mIcon.mInfo);
            if (ref != null) {
                mIcon.getContext().startActivity(
                        PreferenceActivity.createIntent(
                                mIcon.getContext(),
                                new PrimeDrawerFolderAdvanced(ref.tabId, ref.folderId)));
            }
        });
        dialog.setOnShowListener(ignored ->
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
                    String title = input.getText().toString().trim();
                    if (title.isEmpty()) return;
                    PrimeFolderRef ref = getPrimeRef(mIcon.mInfo);
                    if (mIcon.isInAppDrawer() && ref != null) {
                        new PrimeDrawerTabsRepository(mIcon.getContext())
                                .renameFolder(ref.tabId, ref.folderId, title);
                        mIcon.mInfo.setTitle(title, null);
                    } else {
                        Launcher launcher = Launcher.getLauncher(mIcon.getContext());
                        mIcon.mInfo.setTitle(title, launcher.getModelWriter());
                    }
                    mIcon.onTitleChanged(title);
                    dialog.dismiss();
                }));
        dialog.show();
    }

    private void showRenameDialog() {
        EditText input = new EditText(mIcon.getContext());
        input.setText(mIcon.mInfo.title);
        input.setSelectAllOnFocus(true);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        int padding = dp(24);
        LinearLayout container = new LinearLayout(mIcon.getContext());
        container.setPadding(padding, 0, padding, 0);
        container.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = new AlertDialog.Builder(mIcon.getContext())
                .setTitle(R.string.prime_tab_rename).setView(container)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.prime_tab_rename_action, null).create();
        dialog.setOnShowListener(ignored ->
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
                    String title = input.getText().toString().trim();
                    if (title.isEmpty()) return;
                    PrimeFolderRef ref = getPrimeRef(mIcon.mInfo);
                    if (mIcon.isInAppDrawer() && ref != null) {
                        new PrimeDrawerTabsRepository(mIcon.getContext())
                                .renameFolder(ref.tabId, ref.folderId, title);
                        mIcon.mInfo.setTitle(title, null);
                    } else {
                        Launcher launcher = Launcher.getLauncher(mIcon.getContext());
                        mIcon.mInfo.setTitle(title, launcher.getModelWriter());
                    }
                    mIcon.onTitleChanged(title);
                    dialog.dismiss();
                }));
        dialog.show();
    }

    public static void showAppsDialogFromSheet(FolderIcon icon) {
        new PrimeFolderLongPressHelper(icon).showAppsDialog();
    }

    private void showAppsDialog() {
        Launcher launcher = Launcher.getLauncher(mIcon.getContext());
        AppInfo[] apps = launcher.getAppsView().getAppsStore().getApps().clone();
        Arrays.sort(apps, Comparator.comparing(
                app -> app.title == null ? "" : app.title.toString(),
                String.CASE_INSENSITIVE_ORDER));

        PrimeFolderRef ref = getPrimeRef(mIcon.mInfo);
        PrimeDrawerTabsRepository repository = new PrimeDrawerTabsRepository(mIcon.getContext());
        Set<String> selected = new HashSet<>();
        for (ItemInfo item : mIcon.mInfo.getContents()) {
            if (item.getTargetComponent() != null) {
                selected.add(new ComponentKey(item.getTargetComponent(), item.user).toString());
            }
        }

        LinearLayout list = new LinearLayout(mIcon.getContext());
        list.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(16);
        list.setPadding(padding, dp(8), padding, dp(8));
        for (AppInfo app : apps) {
            String key = app.toComponentKey().toString();
            if (mIcon.isInAppDrawer() && ref != null
                    && !repository.isAppInTab(app.toComponentKey(), ref.tabId)) continue;
            CheckBox checkBox = new CheckBox(mIcon.getContext());
            checkBox.setText(app.title);
            android.graphics.drawable.Drawable icon = app.newIcon(mIcon.getContext());
            int iconSize = dp(32);
            icon.setBounds(0, 0, iconSize, iconSize);
            checkBox.setCompoundDrawablesRelative(icon, null, null, null);
            checkBox.setCompoundDrawablePadding(dp(12));
            TypedValue textColor = new TypedValue();
            if (mIcon.getContext().getTheme().resolveAttribute(
                    android.R.attr.textColorPrimary, textColor, true)) {
                if (textColor.resourceId != 0) {
                    checkBox.setTextColor(mIcon.getContext().getColorStateList(textColor.resourceId));
                } else {
                    checkBox.setTextColor(textColor.data);
                }
            }
            checkBox.setTag(key);
            checkBox.setChecked(selected.contains(key));
            checkBox.setPadding(dp(8), dp(4), dp(8), dp(4));
            list.addView(checkBox, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        ScrollView scroll = new ScrollView(mIcon.getContext());
        scroll.addView(list);
        AlertDialog dialog = new AlertDialog.Builder(mIcon.getContext())
                .setTitle(mIcon.mInfo.title).setView(scroll)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null).create();
        dialog.setOnShowListener(ignored ->
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
                    Set<ComponentKey> keys = new HashSet<>();
                    for (int i = 0; i < list.getChildCount(); i++) {
                        View child = list.getChildAt(i);
                        if (child instanceof CheckBox && ((CheckBox) child).isChecked()) {
                            ComponentKey key = ComponentKey.fromString((String) child.getTag());
                            if (key != null) keys.add(key);
                        }
                    }
                    if (mIcon.isInAppDrawer() && ref != null) {
                        repository.setFolderApps(ref.tabId, ref.folderId, keys);
                        if (launcher.getAppsView().getFloatingHeaderView() != null) {
                            launcher.getAppsView().getFloatingHeaderView().onPrimeDrawerTabSelected();
                        }
                    } else {
                        mIcon.getFolder().setAppsFromPrimeMenu(keys, apps);
                    }
                    dialog.dismiss();
                }));
        dialog.show();
    }

    private int dp(int value) {
        return Math.round(value * mIcon.getResources().getDisplayMetrics().density);
    }

    public static PrimeDrawerFolderVisualOverrides getVisualOverrides(Context context, FolderInfo info) {
        PrimeDrawerTabsRepository repository = new PrimeDrawerTabsRepository(context);

        // A real Workspace folder must be independent from the virtual Prime drawer folder it may
        // have originated from. Older/in-memory FolderInfo instances can still be present in
        // PRIME_FOLDERS, so never let that stale drawer reference shadow the Home overrides.
        if (info.container != ItemInfo.NO_ID && info.id >= 0) {
            return repository.getHomeFolderVisualOverrides(info.id);
        }

        PrimeFolderRef ref = getPrimeRef(info);
        if (ref != null) {
            return repository.getResolvedFolderVisualOverrides(ref.tabId, ref.folderId);
        }
        if (info.container == ItemInfo.NO_ID && info.id >= 0) {
            return repository.getDrawerFolderVisualOverrides(info.id);
        }
        return null;
    }

    public static void copyVisualOverridesToHome(Context context, FolderInfo sourceInfo, FolderInfo homeInfo) {
        if (homeInfo.id < 0) return;
        PrimeDrawerTabsRepository repository = new PrimeDrawerTabsRepository(context);
        PrimeFolderRef ref = getPrimeRef(sourceInfo);
        // Copy only overrides explicitly set on the source folder. Category-inherited
        // colors must not become persistent Home overrides, otherwise they mask semantic
        // HOME_FOLDER_* theme colors after the folder is dropped on Workspace.
        PrimeDrawerFolderVisualOverrides overrides = ref != null
                ? repository.getFolderVisualOverrides(ref.tabId, ref.folderId)
                : sourceInfo.id >= 0
                        ? repository.getDrawerFolderVisualOverrides(sourceInfo.id)
                        : null;
        if (overrides != null) {
            repository.setHomeFolderVisualOverrides(homeInfo.id, overrides);
        }
    }

    public static void setWorkspaceAppsFromSheet(FolderIcon icon, java.util.List<String> componentKeys) {
        Launcher launcher = Launcher.getLauncher(icon.getContext());
        AppInfo[] apps = launcher.getAppsView().getAppsStore().getApps().clone();
        Set<ComponentKey> keys = new HashSet<>();
        for (String value : componentKeys) {
            ComponentKey key = ComponentKey.fromString(value);
            if (key != null) keys.add(key);
        }
        icon.getFolder().setAppsFromPrimeMenu(keys, apps);
    }

    private static PrimeFolderRef getPrimeRef(FolderInfo info) {
        synchronized (PRIME_FOLDERS) {
            return PRIME_FOLDERS.get(info);
        }
    }

    private static final class PrimeFolderRef {
        final String tabId;
        final String folderId;
        PrimeFolderRef(String tabId, String folderId) {
            this.tabId = tabId;
            this.folderId = folderId;
        }
    }
}
