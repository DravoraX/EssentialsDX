package com.dravorax.essentialsdx.user;

import com.dravorax.essentialsdx.user.PlayerSpeedRepository.Mode;
import com.dravorax.essentialsdx.user.PlayerSpeedRepository.Speeds;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Objects;
import java.util.UUID;

/** Shared speed rows. The regional ledger owns the connection, transaction and authority fence. */
public final class RegionalSpeedStore {
    private RegionalSpeedStore() { }

    /** Call under the regional schema advisory lock. */
    public static void initialize(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS edx_region_speeds (
                        player_id UUID PRIMARY KEY,
                        walk_level INTEGER CHECK (walk_level BETWEEN 1 AND 10),
                        fly_level INTEGER CHECK (fly_level BETWEEN 1 AND 10)
                    )
                    """);
        }
    }

    public static Speeds read(Connection connection, UUID player) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT walk_level, fly_level FROM edx_region_speeds WHERE player_id=?
                """)) {
            statement.setObject(1, player);
            try (var row = statement.executeQuery()) {
                return row.next() ? new Speeds(row.getObject(1, Integer.class), row.getObject(2, Integer.class))
                        : new Speeds(null, null);
            }
        }
    }

    /** Applies only the specified mode so a walk reset cannot erase the flight level. */
    public static Speeds change(Connection connection, UUID player, Mode mode, Integer level) throws SQLException {
        String column = switch (Objects.requireNonNull(mode)) {
            case WALK -> "walk_level";
            case FLY -> "fly_level";
        };
        try (var update = connection.prepareStatement("INSERT INTO edx_region_speeds (player_id, " + column
                + ") VALUES (?, ?) ON CONFLICT (player_id) DO UPDATE SET " + column + "=EXCLUDED." + column)) {
            update.setObject(1, player);
            update.setObject(2, level, Types.INTEGER);
            update.executeUpdate();
        }
        Speeds saved = read(connection, player);
        if (saved.walk() == null && saved.fly() == null) {
            try (var remove = connection.prepareStatement("""
                    DELETE FROM edx_region_speeds WHERE player_id=? AND walk_level IS NULL AND fly_level IS NULL
                    """)) {
                remove.setObject(1, player);
                remove.executeUpdate();
            }
        }
        return saved;
    }
}
