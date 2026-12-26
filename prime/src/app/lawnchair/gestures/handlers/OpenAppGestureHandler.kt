package app.lawnchair.gestures.handlers

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.UserHandle
import android.widget.Toast
import com.android.launcher3.R
import androidx.core.content.getSystemService
import app.lawnchair.LawnchairLauncher
import app.lawnchair.util.ComponentKeySerializer
import app.lawnchair.util.IntentSerializer
import app.lawnchair.util.UserHandlerSerializer
import com.android.launcher3.util.ComponentKey
import com.android.launcher3.model.PrimeLauncherAliasResolver
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

class OpenAppGestureHandler(
    context: Context,
    private val target: OpenAppTarget,
) : GestureHandler(context) {

    override suspend fun onTrigger(launcher: LawnchairLauncher) {
        when (target) {
            is OpenAppTarget.App -> {
                val key = target.key
                val launcherApps = launcher.getSystemService<LauncherApps>() ?: return
                // Previously exported action shortcuts can contain an old serialized
                // component. Resolve a verified alias on demand without rewriting deep links.
                val component = try {
                    if (launcherApps.isActivityEnabled(key.componentName, key.user)) {
                        key.componentName
                    } else {
                        PrimeLauncherAliasResolver.findChanges(
                            launcher, key.componentName.packageName, key.user,
                        ).replacements[key.componentName] ?: key.componentName
                    }
                } catch (_: SecurityException) {
                    Toast.makeText(launcher, R.string.activity_not_available, Toast.LENGTH_SHORT).show()
                    return
                }
                try {
                    launcherApps.startMainActivity(component, key.user, null, null)
                } catch (_: android.content.ActivityNotFoundException) {
                    // The alias can change again before launch.
                    Toast.makeText(launcher, R.string.activity_not_found, Toast.LENGTH_SHORT).show()
                } catch (_: SecurityException) {
                    // The target or profile is no longer available.
                    Toast.makeText(launcher, R.string.activity_not_available, Toast.LENGTH_SHORT).show()
                }
            }

            is OpenAppTarget.Shortcut -> {
                val launcherApps = launcher.getSystemService<LauncherApps>() ?: return
                try {
                    launcherApps.startShortcut(target.packageName, target.id, null, null, target.user)
                } catch (_: android.content.ActivityNotFoundException) {
                    // Shortcut no longer exists.
                } catch (_: SecurityException) {
                    // Shortcut host access is unavailable.
                } catch (_: IllegalStateException) {
                    // Shortcut is no longer launchable.
                }
            }
        }
    }
}

@Serializable
sealed class OpenAppTarget {
    @Serializable
    @SerialName("app")
    data class App(
        @Serializable(ComponentKeySerializer::class) val key: ComponentKey,
    ) : OpenAppTarget()

    @Serializable
    @SerialName("shortcut")
    data class Shortcut(
        @Serializable(IntentSerializer::class) val intent: Intent,
        @Serializable(UserHandlerSerializer::class) val user: UserHandle,
        val packageName: String,
        val id: String,
    ) : OpenAppTarget()
}
