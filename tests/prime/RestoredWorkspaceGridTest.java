package app.lawnchair.backup;

import java.util.Map;

/** Standalone JVM regression checks; no Android runtime or Gradle required. */
public final class RestoredWorkspaceGridTest {
    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError("Expected " + expected + ", got " + actual);
        }
    }

    private static void reject(String size, int count) {
        try {
            RestoredWorkspaceGrid.resolve(size, count, 0, false, Map.of());
            throw new AssertionError("Invalid metadata accepted: " + size + " / " + count);
        } catch (IllegalArgumentException expected) {
            // Expected.
        }
    }

    public static void main(String[] args) {
        RestoredWorkspaceGrid large = RestoredWorkspaceGrid.resolve("25,35", 5, 0, false,
                Map.of("pref_workspaceColumns", 4, "pref_workspaceRows", 4,
                        "pref_hotseatColumns", 4, "migration_src_db_file", "launcher_4_4_4.db"));
        equal("launcher_35_25_5.db", large.database);
        equal(25, large.preferences.get("pref_workspaceColumns"));
        equal(35, large.preferences.get("pref_workspaceRows"));
        equal(5, large.preferences.get("pref_hotseatColumns"));

        RestoredWorkspaceGrid paged = RestoredWorkspaceGrid.resolve("25,35", 30, 0, false,
                Map.of("pref_hotseatColumns", 5, "pref_hotseatRows", 2, "pref_dockPages", 3));
        equal("launcher_35_25_5.db", paged.database);
        equal(5, paged.preferences.get("pref_hotseatColumns"));
        equal(2, paged.preferences.get("pref_hotseatRows"));
        equal(3, paged.preferences.get("pref_dockPages"));
        equal(30, paged.preferences.get("migration_src_hotseat_count"));

        RestoredWorkspaceGrid folded = RestoredWorkspaceGrid.resolve("6,6", 24, 1, true,
                Map.of("pref_hotseatColumns", 4, "pref_hotseatColumnsUnfolded", 6,
                        "pref_hotseatRows", 2, "pref_dockPages", 2));
        equal("launcher_6_6_4.db", folded.database);
        equal(4, folded.preferences.get("pref_hotseatColumns"));
        equal(6, folded.preferences.get("pref_hotseatColumnsUnfolded"));
        equal(24, folded.preferences.get("migration_src_hotseat_count"));

        RestoredWorkspaceGrid legacy = RestoredWorkspaceGrid.resolve("5,8", 5, 0, false, Map.of());
        equal("launcher_8_5_5.db", legacy.database);
        equal(5, legacy.preferences.get("pref_hotseatColumns"));
        equal(1, legacy.preferences.get("pref_dockPages"));

        RestoredWorkspaceGrid derived = RestoredWorkspaceGrid.resolve("8,9", 11, 0, false,
                Map.of("pref_hotseatRows", 2, "pref_dockPages", 2));
        equal(3, derived.preferences.get("pref_hotseatColumns"));
        equal(11, derived.preferences.get("migration_src_hotseat_count"));

        RestoredWorkspaceGrid fromName = RestoredWorkspaceGrid.resolve("6,6", 12, 1, true,
                Map.of("migration_src_db_file", "launcher_6_6_4.db",
                        "pref_hotseatColumnsUnfolded", 6, "pref_dockPages", 2));
        equal(4, fromName.preferences.get("pref_hotseatColumns"));

        reject("", 5);
        reject("25,0", 5);
        reject("25,35", 0);
        reject("25,35,5", 5);
        reject("x,35", 5);
        System.out.println("RestoredWorkspaceGrid: 11 scenarios passed");
    }
}
