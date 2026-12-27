package com.dravorax.essentialsdx.settings;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

/** PostgreSQL statements for shared preferences. The regional ledger owns transactions and fencing. */
public final class RegionalPreferenceStore {
    private RegionalPreferenceStore() { }

    /** Call with the regional schema advisory lock held. */
    public static void initialize(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_preferences (
                        player_id UUID NOT NULL,
                        preference_key VARCHAR(48) NOT NULL,
                        enabled BOOLEAN NOT NULL,
                        PRIMARY KEY (player_id, preference_key)
                    )
                    """);
        }
    }

    public static Map<Preference, Boolean> read(Connection connection, UUID player) throws SQLException {
        var values = new EnumMap<Preference, Boolean>(Preference.class);
        try (var statement = connection.prepareStatement("""
                SELECT preference_key, enabled FROM edx_region_preferences WHERE player_id=?
                """)) {
            statement.setObject(1, player);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    var preference = PlayerPreferences.option(rows.getString(1));
                    if (preference != null) values.put(preference, rows.getBoolean(2));
                }
            }
        }
        return Map.copyOf(values);
    }

    /** Call in the same transaction as the player's authority fence. */
    public static PlayerPreferences.SharedChange change(Connection connection, UUID player, Preference option,
                                                        boolean expected, boolean next, boolean fallback) throws SQLException {
        final boolean applied;
        if (expected == fallback) {
            try (var statement = connection.prepareStatement("""
                    INSERT INTO edx_region_preferences (player_id, preference_key, enabled) VALUES (?, ?, ?)
                    ON CONFLICT (player_id, preference_key) DO UPDATE SET enabled=EXCLUDED.enabled
                    WHERE edx_region_preferences.enabled=?
                    """)) {
                statement.setObject(1, player);
                statement.setString(2, option.key());
                statement.setBoolean(3, next);
                statement.setBoolean(4, expected);
                applied = statement.executeUpdate() == 1;
            }
        } else {
            try (var statement = connection.prepareStatement("""
                    UPDATE edx_region_preferences SET enabled=?
                    WHERE player_id=? AND preference_key=? AND enabled=?
                    """)) {
                statement.setBoolean(1, next);
                statement.setObject(2, player);
                statement.setString(3, option.key());
                statement.setBoolean(4, expected);
                applied = statement.executeUpdate() == 1;
            }
        }
        return new PlayerPreferences.SharedChange(applied, read(connection, player));
    }
}
