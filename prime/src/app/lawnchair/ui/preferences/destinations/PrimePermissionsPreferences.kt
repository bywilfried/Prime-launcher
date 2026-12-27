package app.lawnchair.ui.preferences.destinations

import android.Manifest
import android.app.Activity
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Process
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.lawnchair.LawnchairAccessibilityService
import app.lawnchair.gestures.handlers.SleepMethodDeviceAdmin
import app.lawnchair.prime.search.PrimeNotificationListener
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.components.layout.PreferenceGroup
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import app.lawnchair.ui.preferences.components.layout.PreferenceTemplate
import app.lawnchair.ui.util.isPlayStoreFlavor
import app.lawnchair.util.FileAccessManager
import com.android.launcher3.R
import com.android.launcher3.notification.NotificationListener
import com.android.launcher3.util.SettingsCache
import com.kieronquinn.app.smartspacer.sdk.SmartspacerConstants

private enum class AccessStatus(val label: Int) {
    GRANTED(R.string.prime_permissions_granted),
    MISSING(R.string.prime_permissions_missing),
    PARTIAL(R.string.prime_permissions_partial),
    COVERED(R.string.prime_permissions_covered),
    UNAVAILABLE(R.string.prime_permissions_unavailable),
}

private fun accessStatus(granted: Boolean) = if (granted) AccessStatus.GRANTED else AccessStatus.MISSING

private fun Context.hasPermission(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

private fun Context.declaredPermissions(): Set<String> = runCatching {
    packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        .requestedPermissions.orEmpty().toSet()
}.getOrDefault(emptySet())

private fun Context.permissionAvailable(permission: String) = runCatching {
    packageManager.getPermissionInfo(permission, 0)
}.isSuccess

private fun Context.hostActivity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        val base = current.baseContext
        if (base === current) break
        current = base
    }
    return current as? Activity
}

private fun Context.appPermissionsIntent() =
    Intent("android.intent.action.MANAGE_APP_PERMISSIONS")
        .putExtra(Intent.EXTRA_PACKAGE_NAME, packageName)

private fun Context.appSettingsIntent() =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))

private fun Context.openSettings(vararg intents: Intent) {
    for (intent in intents) {
        if (runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
    runCatching { startActivity(appSettingsIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private fun Context.listenerGranted(component: ComponentName): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
        val granted = runCatching {
            getSystemService(NotificationManager::class.java)
                ?.isNotificationListenerAccessGranted(component)
        }.getOrNull()
        if (granted != null) return granted
    }
    return Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        .orEmpty().split(':').any { ComponentName.unflattenFromString(it.trim()) == component }
}

private fun Context.openListenerSettings(component: ComponentName) {
    openSettings(
        Intent("android.settings.NOTIFICATION_LISTENER_DETAIL_SETTINGS")
            .putExtra("android.provider.extra.NOTIFICATION_LISTENER_COMPONENT_NAME", component.flattenToString()),
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            .putExtra(":settings:fragment_args_key", component.flattenToString()),
    )
}

/** Only permissions relevant to user-facing Prime features; no automatic grants or feature toggles. */
@Composable
fun PrimePermissionsPreferences(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    val requested = remember(context) {
        context.getSharedPreferences("prime_permission_requests", Context.MODE_PRIVATE)
    }
    val runtimeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        FileAccessManager.getInstance(context).refresh()
        revision++
    }
    LifecycleResumeEffect(context) {
        FileAccessManager.getInstance(context).refresh()
        revision++
        onPauseOrDispose { }
    }

    val declared = remember(context, revision) { context.declaredPermissions() }
    // Read every status again after returning from Android settings or a runtime permission prompt.
    val snapshot = remember(context, revision) {
        val badges = ComponentName(context, NotificationListener::class.java)
        val history = ComponentName(context, PrimeNotificationListener::class.java)
        val accessibility = ComponentName(context, LawnchairAccessibilityService::class.java)
        val administrator = ComponentName(context, SleepMethodDeviceAdmin.SleepDeviceAdmin::class.java)
        val accessibilityGranted = Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1 &&
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty().split(':').any { ComponentName.unflattenFromString(it.trim()) == accessibility }
        PermissionSnapshot(
            badges = context.listenerGranted(badges),
            systemBadges = SettingsCache.INSTANCE.get(context).getValue(SettingsCache.NOTIFICATION_BADGING_URI),
            history = context.listenerGranted(history),
            usage = runCatching {
                context.getSystemService(AppOpsManager::class.java)
                    ?.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) ==
                    AppOpsManager.MODE_ALLOWED
            }.getOrDefault(false),
            accessibility = accessibilityGranted,
            administrator = context.getSystemService(DevicePolicyManager::class.java)
                ?.isAdminActive(administrator) == true,
            allFiles = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager(),
            home = context.packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY,
            )?.activityInfo?.packageName == context.packageName,
            granted = declared.filterTo(mutableSetOf()) { context.hasPermission(it) },
        )
    }

    fun requestRuntime(vararg permissions: String) {
        val missing = permissions.filter { it in declared && context.permissionAvailable(it) && !context.hasPermission(it) }
        if (missing.isEmpty()) {
            context.openSettings(context.appPermissionsIntent(), context.appSettingsIntent())
            return
        }
        val activity = context.hostActivity()
        if (activity != null && missing.all {
                requested.getBoolean(it, false) && !ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
            }) {
            context.openSettings(context.appPermissionsIntent(), context.appSettingsIntent())
            return
        }
        requested.edit().apply { missing.forEach { putBoolean(it, true) } }.apply()
        // Keep the entire media permission group in the same Android 14+ request.
        runtimeLauncher.launch(permissions.filter { it in declared && context.permissionAvailable(it) }.toTypedArray())
    }

    fun runtimeStatus(permission: String) = when {
        permission !in declared || !context.permissionAvailable(permission) -> AccessStatus.UNAVAILABLE
        permission in snapshot.granted -> AccessStatus.GRANTED
        else -> AccessStatus.MISSING
    }

    val badgeComponent = ComponentName(context, NotificationListener::class.java)
    val historyComponent = ComponentName(context, PrimeNotificationListener::class.java)
    val adminComponent = ComponentName(context, SleepMethodDeviceAdmin.SleepDeviceAdmin::class.java)
    val allFilesSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
        Manifest.permission.MANAGE_EXTERNAL_STORAGE in declared && !isPlayStoreFlavor()
    val tasksPermission = "org.tasks.permission.READ_TASKS"
    val smartspacerPermission = "com.kieronquinn.app.smartspacer.permission.ACCESS_SMARTSPACER"

    PreferenceLayout(
        label = stringResource(R.string.prime_permissions_title),
        backArrowVisible = !LocalIsExpandedScreen.current,
        modifier = modifier,
    ) {
        PreferenceGroup(heading = stringResource(R.string.prime_permissions_notifications)) {
            AccessRow(R.string.prime_permissions_badges, R.string.prime_permissions_badges_desc, accessStatus(snapshot.badges)) {
                context.openListenerSettings(badgeComponent)
            }
            AccessRow(
                R.string.prime_permissions_history,
                R.string.prime_permissions_history_desc,
                when {
                    snapshot.history -> AccessStatus.GRANTED
                    snapshot.badges && snapshot.systemBadges -> AccessStatus.COVERED
                    else -> AccessStatus.MISSING
                },
            ) { context.openListenerSettings(historyComponent) }
            if (!snapshot.systemBadges) {
                AccessRow(R.string.prime_permissions_system_badges, R.string.prime_permissions_system_badges_desc, AccessStatus.MISSING) {
                    context.openSettings(Intent("android.settings.NOTIFICATION_SETTINGS"))
                }
            }
            val postGranted = context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true &&
                (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || Manifest.permission.POST_NOTIFICATIONS in snapshot.granted)
            AccessRow(R.string.prime_permissions_post, R.string.prime_permissions_post_desc, accessStatus(postGranted)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    Manifest.permission.POST_NOTIFICATIONS in declared &&
                    !context.hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
                    requestRuntime(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    context.openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                }
            }
        }

        PreferenceGroup(heading = stringResource(R.string.prime_permissions_search)) {
            AccessRow(R.string.prime_permissions_usage, R.string.prime_permissions_usage_desc, accessStatus(snapshot.usage)) {
                context.openSettings(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${context.packageName}")), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
            AccessRow(R.string.prime_permissions_contacts, R.string.prime_permissions_contacts_desc, runtimeStatus(Manifest.permission.READ_CONTACTS)) {
                requestRuntime(Manifest.permission.READ_CONTACTS)
            }
            AccessRow(R.string.prime_permissions_calendar, R.string.prime_permissions_calendar_desc, runtimeStatus(Manifest.permission.READ_CALENDAR)) {
                requestRuntime(Manifest.permission.READ_CALENDAR)
            }
            val tasksStatus = runtimeStatus(tasksPermission)
            AccessRow(R.string.prime_permissions_tasks, R.string.prime_permissions_tasks_desc, tasksStatus,
                if (tasksStatus == AccessStatus.UNAVAILABLE) null else ({ requestRuntime(tasksPermission) }))
        }

        PreferenceGroup(heading = stringResource(R.string.prime_permissions_files)) {
            if (allFilesSupported) {
                AccessRow(R.string.prime_permissions_all_files, R.string.prime_permissions_all_files_desc, accessStatus(snapshot.allFiles)) {
                    context.openSettings(
                        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")),
                        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                    )
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val images = Manifest.permission.READ_MEDIA_IMAGES
                val videos = Manifest.permission.READ_MEDIA_VIDEO
                val visualStatus = when {
                    snapshot.allFiles -> AccessStatus.COVERED
                    images in snapshot.granted && videos in snapshot.granted -> AccessStatus.GRANTED
                    images in snapshot.granted || videos in snapshot.granted ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED in snapshot.granted) -> AccessStatus.PARTIAL
                    else -> AccessStatus.MISSING
                }
                AccessRow(R.string.prime_permissions_visual, R.string.prime_permissions_visual_desc, visualStatus) {
                    if (snapshot.allFiles) context.openSettings(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")))
                    else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) requestRuntime(images, videos, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                    else requestRuntime(images, videos)
                }
                AccessRow(
                    R.string.prime_permissions_audio, R.string.prime_permissions_audio_desc,
                    if (snapshot.allFiles) AccessStatus.COVERED else runtimeStatus(Manifest.permission.READ_MEDIA_AUDIO),
                ) {
                    if (snapshot.allFiles) context.openSettings(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")))
                    else requestRuntime(Manifest.permission.READ_MEDIA_AUDIO)
                }
            } else {
                AccessRow(
                    R.string.prime_permissions_storage, R.string.prime_permissions_storage_desc,
                    if (snapshot.allFiles) AccessStatus.COVERED else runtimeStatus(Manifest.permission.READ_EXTERNAL_STORAGE),
                ) {
                    if (snapshot.allFiles) context.openSettings(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")))
                    else requestRuntime(Manifest.permission.READ_EXTERNAL_STORAGE)
                }
            }
        }

        PreferenceGroup(heading = stringResource(R.string.prime_permissions_gestures)) {
            AccessRow(R.string.prime_permissions_accessibility, R.string.prime_permissions_accessibility_desc, accessStatus(snapshot.accessibility)) {
                context.openSettings(
                    Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                        .putExtra("android.provider.extra.ACCESSIBILITY_SERVICE_COMPONENT_NAME",
                            ComponentName(context, LawnchairAccessibilityService::class.java).flattenToString()),
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                )
            }
            AccessRow(R.string.prime_permissions_admin, R.string.prime_permissions_admin_desc, accessStatus(snapshot.administrator)) {
                if (snapshot.administrator) context.openSettings(Intent("android.settings.DEVICE_ADMIN_SETTINGS"), Intent(Settings.ACTION_SECURITY_SETTINGS))
                else context.openSettings(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                    .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent)
                    .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, context.getString(R.string.dt2s_admin_hint)))
            }
            if (Manifest.permission.CALL_PHONE in declared) {
                AccessRow(R.string.prime_permissions_phone, R.string.prime_permissions_phone_desc, runtimeStatus(Manifest.permission.CALL_PHONE)) {
                    requestRuntime(Manifest.permission.CALL_PHONE)
                }
            }
        }

        PreferenceGroup(heading = stringResource(R.string.prime_permissions_integrations)) {
            AccessRow(R.string.prime_permissions_home, R.string.prime_permissions_home_desc, accessStatus(snapshot.home)) {
                context.openSettings(Intent(Settings.ACTION_HOME_SETTINGS))
            }
            if (smartspacerPermission in declared && context.permissionAvailable(smartspacerPermission)) {
                AccessRow(R.string.prime_permissions_smartspacer, R.string.prime_permissions_smartspacer_desc, runtimeStatus(smartspacerPermission)) {
                    val dangerous = runCatching {
                        (context.packageManager.getPermissionInfo(smartspacerPermission, 0).protectionLevel and
                            PermissionInfo.PROTECTION_MASK_BASE) == PermissionInfo.PROTECTION_DANGEROUS
                    }.getOrDefault(false)
                    if (dangerous && !context.hasPermission(smartspacerPermission)) {
                        requestRuntime(smartspacerPermission)
                    } else {
                        val partner = context.packageManager.getLaunchIntentForPackage(SmartspacerConstants.SMARTSPACER_PACKAGE_NAME)
                        if (partner != null) context.openSettings(partner, context.appPermissionsIntent())
                        else context.openSettings(context.appPermissionsIntent(), context.appSettingsIntent())
                    }
                }
            }
            PreferenceTemplate(
                title = { Text(stringResource(R.string.prime_permissions_android)) },
                description = { Text(stringResource(R.string.prime_permissions_android_desc)) },
                onClick = { context.openSettings(context.appPermissionsIntent(), context.appSettingsIntent()) },
            )
        }
    }
}

private data class PermissionSnapshot(
    val badges: Boolean,
    val systemBadges: Boolean,
    val history: Boolean,
    val usage: Boolean,
    val accessibility: Boolean,
    val administrator: Boolean,
    val allFiles: Boolean,
    val home: Boolean,
    val granted: Set<String>,
)

@Composable
private fun AccessRow(title: Int, description: Int, status: AccessStatus, onClick: (() -> Unit)?) {
    PreferenceTemplate(
        title = { Text(stringResource(title)) },
        description = { Text(stringResource(description)) },
        endWidget = {
            Text(
                text = stringResource(status.label),
                style = MaterialTheme.typography.labelMedium,
                color = if (status == AccessStatus.MISSING) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        onClick = onClick,
    )
}
