package app.lawnchair.search.algorithms

import android.content.Context
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.search.DrawerSearchSectionAdapterItem
import app.lawnchair.search.adapter.SearchAdapterItem
import com.android.launcher3.allapps.BaseAllAppsAdapter
import com.android.launcher3.pm.UserCache

/** Query-local policy: a locked private profile must never produce search results. */
class PrivateSpaceSearchFilter(private val context: Context) {
    private val allowedUsers = HashMap<UserHandle, Boolean>()

    fun allows(user: UserHandle): Boolean {
        if (Build.VERSION.SDK_INT < 35 || user == Process.myUserHandle()) return true
        return allowedUsers.getOrPut(user) {
            val users = UserCache.INSTANCE.get(context)
            // Do not mistake a not-yet-loaded private profile for a work profile.
            if (user !in users.userProfiles) return@getOrPut false
            if (!users.getUserInfo(user).isPrivate) return@getOrPut true
            if (PreferenceManager2.getInstance(context).hidePrivateSpaceInSearch.firstCached()) {
                return@getOrPut false
            }
            runCatching {
                context.getSystemService(UserManager::class.java)?.isQuietModeEnabled(user) == false
            }.getOrDefault(false)
        }
    }

    fun filterAdapterItems(items: List<BaseAllAppsAdapter.AdapterItem>): ArrayList<BaseAllAppsAdapter.AdapterItem> =
        ArrayList(items.mapNotNull { item ->
            if (item is DrawerSearchSectionAdapterItem) {
                val visible = item.results.filter { allows(it.searchTarget.userHandle) }
                when {
                    visible.isEmpty() -> null
                    visible.size == item.results.size -> item
                    else -> DrawerSearchSectionAdapterItem(item.category, item.heading, visible)
                }
            } else {
                val user = (item as? SearchAdapterItem)?.searchTarget?.userHandle ?: item.itemInfo?.user
                item.takeIf { user == null || allows(user) }
            }
        })
}
