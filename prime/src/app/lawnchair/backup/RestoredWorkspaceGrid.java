package app.lawnchair.backup;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Resolves backup grid metadata without consulting a live DeviceProfile. */
public final class RestoredWorkspaceGrid {
    private static final Pattern DB_NAME = Pattern.compile("launcher_(\\d+)_(\\d+)_(\\d+)\\.db");

    public final String database;
    public final Map<String, Object> preferences;

    private RestoredWorkspaceGrid(String database, Map<String, Object> preferences) {
        this.database = database;
        this.preferences = preferences;
    }

    private static int positive(Object value, int fallback) {
        if (value instanceof Number) {
            double number = ((Number) value).doubleValue();
            if (number > 0 && number <= Integer.MAX_VALUE && number == Math.rint(number)) {
                return (int) number;
            }
        }
        return fallback;
    }

    public static RestoredWorkspaceGrid resolve(String size, int capacity, int deviceType,
            boolean foldable, Map<String, ?> source) {
        String[] parts = size.split(",", -1);
        if (parts.length != 2 || capacity <= 0) {
            throw new IllegalArgumentException("Invalid backup grid metadata");
        }
        int columns = Integer.parseInt(parts[0]);
        int rows = Integer.parseInt(parts[1]);
        if (columns <= 0 || rows <= 0) {
            throw new IllegalArgumentException("Invalid backup grid dimensions");
        }

        int dockRows = Math.min(2, positive(source.get("pref_hotseatRows"), 1));
        int pages = Math.min(5, positive(source.get("pref_dockPages"), 1));
        int slotsPerColumn = dockRows * pages;
        int derivedColumns = (int) (((long) capacity + slotsPerColumn - 1) / slotsPerColumn);
        int archivedColumns = positive(source.get("pref_hotseatColumns"), 0);
        // Prime's DB name uses columns, not the total number of dock ranks.
        Object db = source.get("migration_src_db_file");
        Matcher match = DB_NAME.matcher(db instanceof String ? (String) db : "");
        if (archivedColumns == 0 && match.matches()
                && Integer.toString(rows).equals(match.group(1))
                && Integer.toString(columns).equals(match.group(2))) {
            try {
                archivedColumns = positive(Integer.parseInt(match.group(3)), 0);
            } catch (NumberFormatException ignored) {
                // Metadata remains authoritative for an invalid legacy DB name.
            }
        }

        // A folded device has independent open and cover widths. Preserve the backed-up
        // cover width, if known, instead of treating total dock capacity as cover columns.
        int dockColumns = foldable && archivedColumns > 0 ? archivedColumns : derivedColumns;
        if (!foldable && archivedColumns > 0
                && (long) archivedColumns * slotsPerColumn == capacity) {
            dockColumns = archivedColumns;
        }
        String database = "launcher_" + rows + "_" + columns + "_" + dockColumns + ".db";
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("pref_workspaceColumns", columns);
        values.put("pref_workspaceRows", rows);
        values.put("pref_hotseatColumns", dockColumns);
        values.put("pref_hotseatRows", dockRows);
        values.put("pref_dockPages", pages);
        if (foldable) {
            int unfolded = positive(source.get("pref_hotseatColumnsUnfolded"), derivedColumns);
            values.put("pref_hotseatColumnsUnfolded", Math.max(unfolded, derivedColumns));
        }
        values.put("migration_src_workspace_size", columns + "," + rows);
        values.put("migration_src_hotseat_count", capacity);
        values.put("migration_src_device_type", deviceType);
        values.put("migration_src_db_file", database);
        return new RestoredWorkspaceGrid(database, values);
    }
}
