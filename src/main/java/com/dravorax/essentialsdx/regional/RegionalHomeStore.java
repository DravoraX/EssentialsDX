package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravorax.essentialsdx.util.NamePolicy;
import java.sql.*;
import java.util.*;

/** Shared homes only. No snapshot import, local fallback or additional pool.
 * The authority lock, optimistic home revision and immutable edit receipt commit
 * together. All callers serialize admitted edits with the capture FIFO. */
final class RegionalHomeStore {
    static final int MAX_HOMES = 1000;
    record Home(String name, UUID revision, RegionalSettings.Point point, String icon) {
        Home(String name, UUID revision, RegionalSettings.Point point) { this(name, revision, point, null); }
    }
    enum Action { SET, DELETE, RENAME, ICON }
    enum Result { SAVED, DELETED, RENAMED, ICON_SAVED, STALE, CONFLICT, LIMIT }
    record Edit(UUID id, UUID player, Action action, String name, String replacement,
                UUID expected, RegionalSettings.Point point, String icon) {
        Edit(UUID id, UUID player, Action action, String name, String replacement, UUID expected, RegionalSettings.Point point) {
            this(id, player, action, name, replacement, expected, point, null);
        }
        Edit {
            Objects.requireNonNull(id); Objects.requireNonNull(player); Objects.requireNonNull(action);
            name = normalize(name);
            if (action == Action.RENAME) replacement = normalize(replacement);
            else if (replacement != null) throw new IllegalArgumentException("Unexpected replacement");
            if ((action == Action.SET) != (point != null)) throw new IllegalArgumentException("Invalid edit location");
            if (action != Action.SET && expected == null) throw new IllegalArgumentException("Missing reviewed revision");
            if (icon != null && (action != Action.ICON || !icon.matches("[A-Z0-9_]{1,64}")))
                throw new IllegalArgumentException("Invalid home icon material");
        }
    }
    private final RegionalLedger ledger;
    RegionalHomeStore(RegionalLedger ledger) {
        this.ledger = ledger;
        ledger.transaction(c -> {
            try (var s=c.createStatement()) {
                s.execute("SELECT pg_advisory_xact_lock(1942218501)");
                s.execute("CREATE TABLE IF NOT EXISTS edx_region_home_schema (singleton BOOLEAN PRIMARY KEY CHECK(singleton),version INTEGER NOT NULL)");
                s.execute("INSERT INTO edx_region_home_schema(singleton,version) VALUES(true,1) ON CONFLICT DO NOTHING");
                try(var version=s.executeQuery("SELECT version FROM edx_region_home_schema WHERE singleton=true FOR UPDATE")){if(!version.next()||version.getInt(1)!=1)throw new IllegalStateException("Unsupported regional homes schema");}
                s.execute("CREATE TABLE IF NOT EXISTS edx_region_home (player_id UUID NOT NULL,name VARCHAR(24) NOT NULL CHECK(name ~ '^[a-z0-9_-]{1,24}$'),revision UUID NOT NULL,world VARCHAR(64) NOT NULL,x DOUBLE PRECISION NOT NULL CHECK(x BETWEEN -32000000 AND 32000000),y DOUBLE PRECISION NOT NULL CHECK(y BETWEEN -2048 AND 4096),z DOUBLE PRECISION NOT NULL CHECK(z BETWEEN -32000000 AND 32000000),yaw REAL NOT NULL CHECK(yaw BETWEEN -360 AND 360),pitch REAL NOT NULL CHECK(pitch BETWEEN -90 AND 90),PRIMARY KEY(player_id,name))");
                s.execute("CREATE TABLE IF NOT EXISTS edx_region_home_edit (id UUID PRIMARY KEY,player_id UUID NOT NULL,session_id UUID NOT NULL,token BIGINT NOT NULL,action VARCHAR(8) NOT NULL,name VARCHAR(24) NOT NULL,replacement VARCHAR(24),expected UUID,world VARCHAR(64),x DOUBLE PRECISION,y DOUBLE PRECISION,z DOUBLE PRECISION,yaw REAL,pitch REAL,result VARCHAR(12) NOT NULL,created TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp())");
                s.execute("ALTER TABLE edx_region_home ADD COLUMN IF NOT EXISTS icon VARCHAR(64)");
                s.execute("ALTER TABLE edx_region_home_edit ADD COLUMN IF NOT EXISTS icon VARCHAR(64)");
                s.execute("CREATE INDEX IF NOT EXISTS edx_region_home_edit_owner ON edx_region_home_edit(player_id,created)");
            } return null;
        });
    }
    static String normalize(String name) {
        if (!NamePolicy.validDestinationName(name)) throw new IllegalArgumentException("Invalid home name");
        return name.toLowerCase(Locale.ROOT);
    }
    List<Home> list(UUID player) {
        return ledger.transaction(c -> {
            try(var q=c.prepareStatement("SELECT name,revision,world,x,y,z,yaw,pitch,icon FROM edx_region_home WHERE player_id=? ORDER BY name LIMIT 1001")) {
                q.setObject(1,player); try(var r=q.executeQuery()) {
                    var homes=new ArrayList<Home>(); while(r.next())homes.add(home(r));
                    if(homes.size()>MAX_HOMES)throw new IllegalStateException("Home capacity exceeded");
                    return List.copyOf(homes);
                }
            }
        });
    }
    Optional<Home> find(UUID player,String name) { String key=normalize(name); return ledger.transaction(c->find(c,player,key)); }
    boolean matches(UUID player,String name,UUID revision) { return find(player,name).filter(home->home.revision().equals(revision)).isPresent(); }
    private static Optional<Home> find(Connection c,UUID player,String name)throws SQLException {
        try(var q=c.prepareStatement("SELECT name,revision,world,x,y,z,yaw,pitch,icon FROM edx_region_home WHERE player_id=? AND name=?")) {
            q.setObject(1,player);q.setString(2,name);try(var r=q.executeQuery()){return r.next()?Optional.of(home(r)):Optional.empty();}
        }
    }
    private static Home home(ResultSet r)throws SQLException {
        return new Home(r.getString(1),r.getObject(2,UUID.class),new RegionalSettings.Point(r.getString(3),r.getDouble(4),r.getDouble(5),r.getDouble(6),r.getFloat(7),r.getFloat(8)),r.getString(9));
    }
    Result apply(Edit edit,FencedPlayerWrite authority,int limit) {
        if(limit<0||limit>MAX_HOMES)throw new IllegalArgumentException("Invalid home allowance");
        return ledger.transaction(c->{
            RegionalLedger.fence(c,edit.player(),authority);
            try(var q=c.prepareStatement("SELECT player_id,action,name,replacement,expected,world,x,y,z,yaw,pitch,result,icon FROM edx_region_home_edit WHERE id=?")) {
                q.setObject(1,edit.id());try(var r=q.executeQuery()){if(r.next()){
                    var previous=new Edit(edit.id(),r.getObject(1,UUID.class),Action.valueOf(r.getString(2)),r.getString(3),r.getString(4),r.getObject(5,UUID.class),
                            r.getString(6)==null?null:new RegionalSettings.Point(r.getString(6),r.getDouble(7),r.getDouble(8),r.getDouble(9),r.getFloat(10),r.getFloat(11)),r.getString(13));
                    if(!edit.equals(previous))throw new IllegalStateException("Home edit ID conflict");
                    return Result.valueOf(r.getString(12));
                }}
            }
            var current=find(c,edit.player(),edit.name());
            Result result;
            if(!Objects.equals(edit.expected(),current.map(Home::revision).orElse(null)))result=Result.STALE;
            else if(edit.action()==Action.SET&&current.isEmpty()&&count(c,edit.player())>=limit)result=Result.LIMIT;
            else if(edit.action()==Action.RENAME&&(edit.name().equals(edit.replacement())||find(c,edit.player(),edit.replacement()).isPresent()))result=Result.CONFLICT;
            else {
                switch(edit.action()) {
                    case SET -> {try(var q=c.prepareStatement("INSERT INTO edx_region_home(player_id,name,revision,world,x,y,z,yaw,pitch) VALUES(?,?,?,?,?,?,?,?,?) ON CONFLICT(player_id,name) DO UPDATE SET revision=EXCLUDED.revision,world=EXCLUDED.world,x=EXCLUDED.x,y=EXCLUDED.y,z=EXCLUDED.z,yaw=EXCLUDED.yaw,pitch=EXCLUDED.pitch")){
                        q.setObject(1,edit.player());q.setString(2,edit.name());q.setObject(3,UUID.randomUUID());point(q,4,edit.point());q.executeUpdate();}}
                    case DELETE -> {try(var q=c.prepareStatement("DELETE FROM edx_region_home WHERE player_id=? AND name=?")){q.setObject(1,edit.player());q.setString(2,edit.name());q.executeUpdate();}}
                    case RENAME -> {try(var q=c.prepareStatement("UPDATE edx_region_home SET name=?,revision=? WHERE player_id=? AND name=?")){q.setString(1,edit.replacement());q.setObject(2,UUID.randomUUID());q.setObject(3,edit.player());q.setString(4,edit.name());q.executeUpdate();}}
                    case ICON -> {
                        if (!Objects.equals(current.orElseThrow().icon(), edit.icon())) {
                            try (var q = c.prepareStatement("UPDATE edx_region_home SET icon=?,revision=? WHERE player_id=? AND name=?")) {
                                q.setString(1, edit.icon()); q.setObject(2, UUID.randomUUID());
                                q.setObject(3, edit.player()); q.setString(4, edit.name()); q.executeUpdate();
                            }
                        }
                    }
                }
                result=switch(edit.action()){case SET->Result.SAVED;case DELETE->Result.DELETED;case RENAME->Result.RENAMED;case ICON->Result.ICON_SAVED;};
            }
            try(var q=c.prepareStatement("INSERT INTO edx_region_home_edit(id,player_id,session_id,token,action,name,replacement,expected,world,x,y,z,yaw,pitch,result,icon) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
                q.setObject(1,edit.id());q.setObject(2,edit.player());q.setObject(3,authority.sessionId());q.setLong(4,authority.fencingToken());q.setString(5,edit.action().name());q.setString(6,edit.name());q.setString(7,edit.replacement());q.setObject(8,edit.expected());point(q,9,edit.point());q.setString(15,result.name());q.setString(16,edit.icon());q.executeUpdate();
            }
            return result;
        });
    }
    private static int count(Connection c,UUID player)throws SQLException {try(var q=c.prepareStatement("SELECT COUNT(*) FROM edx_region_home WHERE player_id=?")){q.setObject(1,player);try(var r=q.executeQuery()){r.next();return r.getInt(1);}}}
    private static void point(PreparedStatement q,int start,RegionalSettings.Point p)throws SQLException {
        q.setString(start,p==null?null:p.worldId());q.setObject(start+1,p==null?null:p.x());q.setObject(start+2,p==null?null:p.y());q.setObject(start+3,p==null?null:p.z());q.setObject(start+4,p==null?null:p.yaw());q.setObject(start+5,p==null?null:p.pitch());
    }
}
