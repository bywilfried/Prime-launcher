package com.android.launcher3.model;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Process;
import android.os.UserHandle;
import android.util.Log;

import com.android.launcher3.util.ComponentKey;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.lawnchair.prime.drawer.PrimeDrawerTabsRepository;

/**
 * An icon switch can disable one activity-alias and enable another, sometimes in two
 * package-change events. Match manifest targets, not package names or icon labels.
 */
public final class PrimeLauncherAliasResolver {
    private static final String TAG = "PrimeLauncherAliases";

    private PrimeLauncherAliasResolver() {}

    public static final class Changes {
        public final Map<ComponentName, ComponentName> replacements = new HashMap<>();
        public final Set<ComponentName> pending = new HashSet<>();
    }

    public static Changes findChanges(Context context, String packageName, UserHandle user) {
        Changes changes = new Changes();
        // PackageManager exposes disabled manifest aliases for the current Android user.
        // Never infer another profile's manifest state using the personal profile.
        if (!Process.myUserHandle().equals(user)) return changes;
        try {
            LauncherApps launcherApps = context.getSystemService(LauncherApps.class);
            if (launcherApps == null || !launcherApps.isPackageEnabled(packageName, user)) {
                return changes;
            }
            Set<ComponentName> active = new HashSet<>();
            for (LauncherActivityInfo info : launcherApps.getActivityList(packageName, user)) {
                active.add(info.getComponentName());
            }

            Intent query = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName);
            List<ResolveInfo> declared = context.getPackageManager().queryIntentActivities(
                    query, PackageManager.MATCH_DISABLED_COMPONENTS);
            Map<ComponentName, Set<ComponentName>> byTarget = new HashMap<>();
            for (ResolveInfo resolve : declared) {
                ActivityInfo info = resolve.activityInfo;
                if (info == null || !packageName.equals(info.packageName)) continue;
                ComponentName component = new ComponentName(packageName, info.name);
                String target = info.targetActivity != null ? info.targetActivity : info.name;
                if (target.startsWith(".")) target = packageName + target;
                ComponentName canonical = new ComponentName(packageName, target);
                byTarget.computeIfAbsent(canonical, key -> new HashSet<>()).add(component);
            }
            for (Set<ComponentName> family : byTarget.values()) {
                // A lone disabled activity is not evidence of an icon switch. At least
                // two declared launcher entries must point at exactly the same activity.
                if (family.size() < 2) continue;
                List<ComponentName> enabled = new ArrayList<>();
                for (ComponentName component : family) {
                    if (active.contains(component)) enabled.add(component);
                }
                for (ComponentName component : family) {
                    if (active.contains(component)) continue;
                    if (enabled.size() == 1) {
                        changes.replacements.put(component, enabled.get(0));
                    } else {
                        // No enabled sibling yet, or the choice is ambiguous: do not
                        // delete the user's existing workspace item or guess a target.
                        changes.pending.add(component);
                    }
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Unable to inspect launcher aliases for " + packageName, e);
        }
        return changes;
    }

    /** Load-time reconciliation is restricted to packages with missing saved components. */
    public static void reconcileDrawer(Context context, UserHandle user,
            List<LauncherActivityInfo> activities) {
        if (!Process.myUserHandle().equals(user)) return;
        PrimeDrawerTabsRepository repository = new PrimeDrawerTabsRepository(context);
        Set<ComponentName> active = new HashSet<>();
        Set<String> installed = new HashSet<>();
        for (LauncherActivityInfo info : activities) {
            active.add(info.getComponentName());
            installed.add(info.getComponentName().getPackageName());
        }
        Set<String> candidates = new HashSet<>();
        for (ComponentKey key : repository.getStoredAppKeys()) {
            if (user.equals(key.user) && !active.contains(key.componentName)
                    && installed.contains(key.componentName.getPackageName())) {
                candidates.add(key.componentName.getPackageName());
            }
        }
        for (String packageName : candidates) {
            Changes changes = findChanges(context, packageName, user);
            repository.migrateAppAliases(changes.replacements, user);
        }
    }
}
