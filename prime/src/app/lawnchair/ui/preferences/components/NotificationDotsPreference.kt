/*
 * Copyright 2021, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.ui.preferences.components

import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.util.lifecycleState
import com.android.launcher3.R
import com.android.launcher3.notification.NotificationListener
import com.android.launcher3.settings.SettingsActivity.EXTRA_FRAGMENT_ARGS
import com.android.launcher3.settings.SettingsActivity.EXTRA_FRAGMENT_HIGHLIGHT_KEY
import com.android.launcher3.util.SettingsCache
import com.android.launcher3.util.SettingsCache.NOTIFICATION_BADGING_URI
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow

@Composable
fun NotificationDotsPreference(
    enabled: Boolean,
    serviceEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val dotPreferences = remember(context) {
        context.getSharedPreferences("prime_notification_display", Context.MODE_PRIVATE)
    }
    var dotsVisible by remember(dotPreferences) {
        mutableStateOf(dotPreferences.getBoolean("show_dots", true))
    }
    var showAccessDialog by remember { mutableStateOf(false) }
    fun setDotsVisible(visible: Boolean) {
        dotsVisible = visible
        dotPreferences.edit().putBoolean("show_dots", visible).apply()
        // The visibility preference must stay independent of access to notifications.
        val activity = context as? android.app.Activity
        fun refresh(node: android.view.View) {
            node.invalidate()
            if (node is android.view.ViewGroup) {
                for (index in 0 until node.childCount) refresh(node.getChildAt(index))
            }
        }
        activity?.window?.decorView?.let(::refresh)
        if (visible && !serviceEnabled) showAccessDialog = true
    }

    PreferenceTemplate(
        title = { Text(text = stringResource(id = R.string.notification_dots)) },
        modifier = modifier,
        description = {
            Text(text = stringResource(
                if (dotsVisible) R.string.prime_notification_dots_visible
                else R.string.prime_notification_dots_hidden,
            ))
        },
        endWidget = {
            Switch(
                checked = dotsVisible,
                onCheckedChange = ::setDotsVisible,
            )
        },
        onClick = { setDotsVisible(!dotsVisible) },
    )

    if (dotsVisible && !serviceEnabled) {
        PreferenceTemplate(
            title = {
                Text(
                    text = stringResource(R.string.missing_notification_access_label),
                    color = MaterialTheme.colorScheme.error,
                )
            },
            description = {
                Text(stringResource(
                    R.string.prime_notification_dots_access_desc,
                    stringResource(R.string.derived_app_name),
                ))
            },
            onClick = { showAccessDialog = true },
        )
    }

    if (dotsVisible && !enabled) {
        PreferenceTemplate(
            title = {
                Text(
                    text = stringResource(R.string.prime_notification_dots_system_disabled),
                    color = MaterialTheme.colorScheme.error,
                )
            },
            description = { Text(stringResource(R.string.prime_notification_dots_system_disabled_desc)) },
            onClick = {
                try {
                    context.startActivity(Intent("android.settings.NOTIFICATION_SETTINGS"))
                } catch (_: ActivityNotFoundException) {
                    context.startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            },
        )
    }

    if (showAccessDialog && !serviceEnabled) {
        NotificationAccessConfirmation(onDismissRequest = { showAccessDialog = false })
    }

}

@Composable
fun NotificationAccessConfirmation(
    modifier: Modifier = Modifier,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    val appName = stringResource(id = R.string.derived_app_name)

    PermissionDialog(
        title = stringResource(id = R.string.missing_notification_access_label),
        modifier = modifier,
        text = stringResource(id = R.string.prime_notification_dots_access_desc, appName),
        isPermanentlyDenied = true,
        onConfirm = {},
        onDismiss = onDismissRequest,
        onGoToSettings = {
            onDismissRequest()

            val cn = ComponentName(context, NotificationListener::class.java)
            val showFragmentArgs = Bundle()
            showFragmentArgs.putString(
                EXTRA_FRAGMENT_HIGHLIGHT_KEY,
                cn.flattenToString(),
            )

            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_FRAGMENT_HIGHLIGHT_KEY, cn.flattenToString())
                .putExtra(EXTRA_FRAGMENT_ARGS, showFragmentArgs)
            // Android 11+ supports a component-specific settings page. Fall back to the
            // original listener list on devices that do not implement it.
            val detail = Intent("android.settings.NOTIFICATION_LISTENER_DETAIL_SETTINGS")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("android.provider.extra.NOTIFICATION_LISTENER_COMPONENT_NAME", cn.flattenToString())
            try {
                context.startActivity(detail)
            } catch (_: ActivityNotFoundException) {
                context.startActivity(intent)
            } catch (_: SecurityException) {
                context.startActivity(intent)
            }
        },
    )
}

fun notificationDotsEnabled(context: Context) = callbackFlow {
    val observer = SettingsCache.OnChangeListener {
        val enabled = SettingsCache.INSTANCE.get(context).getValue(NOTIFICATION_BADGING_URI)
        trySend(enabled)
    }
    val settingsCache = SettingsCache.INSTANCE.get(context)
    observer.onSettingsChanged(false)
    settingsCache.register(NOTIFICATION_BADGING_URI, observer)
    awaitClose { settingsCache.unregister(NOTIFICATION_BADGING_URI, observer) }
}

fun isNotificationServiceEnabled(context: Context): Boolean {
    val component = ComponentName(context, NotificationListener::class.java)
    // Check this exact component, not the package: Prime Search has a separate listener,
    // and Dev and Release have separate application IDs.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
        val granted = runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.isNotificationListenerAccessGranted(component)
        }.getOrNull()
        if (granted != null) return granted
    }
    return Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        .orEmpty()
        .split(':')
        .any { ComponentName.unflattenFromString(it.trim()) == component }
}

@Composable
fun notificationServiceEnabled(): Boolean {
    val context = LocalContext.current
    var granted by remember(context) { mutableStateOf(isNotificationServiceEnabled(context)) }
    val resumed = lifecycleState().isAtLeast(Lifecycle.State.RESUMED)

    DisposableEffect(context, resumed) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                granted = isNotificationServiceEnabled(context)
            }
        }
        val resolver = context.contentResolver
        resolver.registerContentObserver(
            Settings.Secure.getUriFor("enabled_notification_listeners"),
            false,
            observer,
        )
        granted = isNotificationServiceEnabled(context)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return granted
}
