package com.android.launcher3.allapps;

import com.android.launcher3.model.data.FolderInfo;
import com.android.launcher3.model.data.ItemInfo;
import com.android.launcher3.model.data.ItemInfoWithIcon;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Snapshot of a drawer folder at projection time. DiffUtil must not compare the
 * mutable FolderInfo or WorkspaceItemInfo instances attached to an old view.
 */
final class DrawerFolderSnapshot {
    private final List<Object> header;
    private final List<List<Object>> children;

    private DrawerFolderSnapshot(List<Object> header, List<List<Object>> children) {
        this.header = header;
        this.children = children;
    }

    static DrawerFolderSnapshot capture(FolderInfo folder, Object visualState) {
        List<Object> header = Arrays.asList(
                Objects.toString(folder.title, ""), folder.options, visualState);
        List<List<Object>> children = new ArrayList<>();
        for (ItemInfo child : folder.getContents()) {
            String intent = child.getIntent() == null ? null : child.getIntent().toUri(0);
            ItemInfoWithIcon icon = child instanceof ItemInfoWithIcon
                    ? (ItemInfoWithIcon) child : null;
            children.add(Arrays.asList(child.getStableId(), child.user, child.itemType, intent,
                    Objects.toString(child.title, ""), Objects.toString(child.contentDescription, ""),
                    icon == null ? null : icon.bitmap,
                    icon == null ? 0 : icon.runtimeStatusFlags));
        }
        return new DrawerFolderSnapshot(header, children);
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof DrawerFolderSnapshot)) return false;
        DrawerFolderSnapshot snapshot = (DrawerFolderSnapshot) other;
        return header.equals(snapshot.header) && children.equals(snapshot.children);
    }

    @Override
    public int hashCode() {
        return Objects.hash(header, children);
    }
}
