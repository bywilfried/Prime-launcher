package app.lawnchair.prime.drawer

import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.model.data.ItemInfoWithIcon
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.android.launcher3.util.ComponentKey

/** Resolves the selected app from live folder contents, not a stale independent icon cache. */
object PrimeFolderCoverMode {
    @JvmStatic
    fun resolve(icon: FolderIcon): ItemInfoWithIcon? {
        val info = icon.mInfo ?: return null
        if (!PrimeFolderLongPressHelper.shouldHandle(icon)) return null
        val overrides = PrimeFolderLongPressHelper.getVisualOverrides(icon.context, info)
        val prefs = PreferenceManager2.getInstance(icon.context)
        val enabled = overrides?.coverMode ?: prefs.folderCoverMode.firstCached(prefs)
        if (!enabled) return null
        val candidates = info.getContents().filterIsInstance<ItemInfoWithIcon>().filter {
            (it is AppInfo || it is WorkspaceItemInfo) && it.targetComponent != null
        }
        val key = overrides?.coverAppKey
        return if (key == null) candidates.firstOrNull()
        else candidates.firstOrNull { ComponentKey(it.targetComponent, it.user).toString() == key }
    }
}
