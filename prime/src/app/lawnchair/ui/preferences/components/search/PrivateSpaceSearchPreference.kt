package app.lawnchair.ui.preferences.components.search

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.ui.preferences.components.controls.SwitchPreference
import com.android.launcher3.R
import com.android.launcher3.pm.UserCache
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

@Composable
internal fun PrivateSpaceSearchPreference() {
    val context = LocalContext.current
    if (Build.VERSION.SDK_INT < 35) return
    val hasPrivateSpace by produceState(false, context) {
        val users = UserCache.INSTANCE.get(context)
        value = withContext(MODEL_EXECUTOR.asCoroutineDispatcher()) {
            users.userProfiles.any { users.getUserInfo(it).isPrivate }
        }
    }
    if (hasPrivateSpace) {
        SwitchPreference(
            adapter = preferenceManager2().hidePrivateSpaceInSearch.getAdapter(),
            label = stringResource(R.string.hide_private_space_in_search_results),
            description = stringResource(R.string.hide_private_space_in_search_description),
        )
    }
}
