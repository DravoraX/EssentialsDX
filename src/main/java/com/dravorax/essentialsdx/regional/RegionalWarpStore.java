package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.FencedPlayerWrite;
import java.sql.*;
import java.util.*;

/** Global warp namespace. Actor fencing, reviewed revision, change sequence and
 * immutable receipt commit together. No Bukkit access or extra connection pool. */
final class RegionalWarpStore {
    static final int MAX_WARPS = 1000;
    record Warp(String name, UUID revision, RegionalSettings.Point point) { }
    record Snapshot(long revision, List<Warp> warps) { }
    enum Result { SAVED, DELETED, STALE, LIMIT }
    record Edit(UUID id, UUID actor, String name, UUID expected, RegionalSettings.Point point) {
        Edit { Objects.requireNonNull(id); Objects.requireNonNull(actor); name=RegionalHomeStore.normalize(name);
            if(point==null&&expected==null)throw new IllegalArgumentException("Missing reviewed warp"); }
    }
    private final RegionalLedger ledger;

    RegionalWarpStore(RegionalLedger ledger) {
        this.ledger=ledger;
        ledger.transaction(c->{
            try(var s=c.createStatement()) {
                s.execute("SELECT pg_advisory_xact_lock(1942218501)");
                s.execute("CREATE TABLE IF NOT EXISTS edx_region_warp_meta (singleton BOOLEAN PRIMARY KEY CHECK(singleton),schema_version INTEGER NOT NULL,revision BIGINT NOT NULL CHECK(revision>=0))");
                s.execute("INSERT INTO edx_region_warp_meta VALUES(true,1,0) ON CONFLICT DO NOTHING");
                try(var r=s.executeQuery("SELECT schema_version FROM edx_region_warp_meta WHERE singleton=true FOR UPDATE")) {
                    if(!r.next()||r.getInt(1)!=1)throw new IllegalStateException("Unsupported regional warps schema");
                }
                s.execute("CREATE TABLE IF NOT EXISTS edx_region_warp (name VARCHAR(24) PRIMARY KEY CHECK(name ~ '^[a-z0-9_-]{1,24}$'),revision UUID NOT NULL,world VARCHAR(64) NOT NULL,x DOUBLE PRECISION NOT NULL CHECK(x BETWEEN -32000000 AND 32000000),y DOUBLE PRECISION NOT NULL CHECK(y BETWEEN -2048 AND 4096),z DOUBLE PRECISION NOT NULL CHECK(z BETWEEN -32000000 AND 32000000),yaw REAL NOT NULL CHECK(yaw BETWEEN -360 AND 360),pitch REAL NOT NULL CHECK(pitch BETWEEN -90 AND 90))");
                s.execute("CREATE TABLE IF NOT EXISTS edx_region_warp_edit (id UUID PRIMARY KEY,actor UUID NOT NULL,session_id UUID NOT NULL,token BIGINT NOT NULL,name VARCHAR(24) NOT NULL,expected UUID,world VARCHAR(64),x DOUBLE PRECISION,y DOUBLE PRECISION,z DOUBLE PRECISION,yaw REAL,pitch REAL,result VARCHAR(12) NOT NULL,created TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp())");
                s.execute("CREATE INDEX IF NOT EXISTS edx_region_warp_edit_actor ON edx_region_warp_edit(actor,created)");
            } return null;
        });
    }

    Snapshot snapshot() { return changedSince(-1).orElseThrow(); }
    Optional<Snapshot> changedSince(long previous) {
        return ledger.transaction(c->{
            // Shared meta lock makes revision and bounded rows one coherent snapshot.
            // Writers take the exclusive lock; no API calls occur inside either lock.
            long revision;
            try(var s=c.createStatement();var r=s.executeQuery("SELECT revision FROM edx_region_warp_meta WHERE singleton=true FOR SHARE")) {
                if(!r.next())throw new IllegalStateException("Missing warp metadata"); revision=r.getLong(1);
            }
            if(revision==previous)return Optional.empty();
            try(var s=c.createStatement();var r=s.executeQuery("SELECT name,revision,world,x,y,z,yaw,pitch FROM edx_region_warp ORDER BY name LIMIT 1001")) {
                var rows=new ArrayList<Warp>();while(r.next())rows.add(warp(r));
                if(rows.size()>MAX_WARPS)throw new IllegalStateException("Warp capacity exceeded");
                return Optional.of(new Snapshot(revision,List.copyOf(rows)));
            }
        });
    }
    Optional<Warp> find(String name) {String key=RegionalHomeStore.normalize(name);return ledger.transaction(c->find(c,key));}
    boolean submitTravel(String name,UUID reviewed,UUID player,UUID operation,FencedPlayerWrite authority) {
        String key=RegionalHomeStore.normalize(name);
        return ledger.transaction(c->{
            RegionalLedger.fence(c,player,authority);
            // Linearize the last revision check with the durable travel intent.
            // A staff edit cannot slip between those two database operations.
            try(var s=c.createStatement();var r=s.executeQuery("SELECT revision FROM edx_region_warp_meta WHERE singleton=true FOR SHARE")){if(!r.next())throw new IllegalStateException("Missing warp metadata");}
            if(find(c,key).filter(w->w.revision().equals(reviewed)).isEmpty())return false;
            RegionalLedger.state(c,player,operation,authority,"READY","SUBMITTED");return true;
        });
    }
    private static Optional<Warp> find(Connection c,String name)throws SQLException {
        try(var q=c.prepareStatement("SELECT name,revision,world,x,y,z,yaw,pitch FROM edx_region_warp WHERE name=?")) {
            q.setString(1,name);try(var r=q.executeQuery()){return r.next()?Optional.of(warp(r)):Optional.empty();}
        }
    }
    private static Warp warp(ResultSet r)throws SQLException {
        return new Warp(r.getString(1),r.getObject(2,UUID.class),new RegionalSettings.Point(r.getString(3),r.getDouble(4),r.getDouble(5),r.getDouble(6),r.getFloat(7),r.getFloat(8)));
    }
    Result apply(Edit edit,FencedPlayerWrite authority) {
        return ledger.transaction(c->{
            RegionalLedger.fence(c,edit.actor(),authority);
            // Global namespace edits share this short lock, including capacity.
            try(var s=c.createStatement();var r=s.executeQuery("SELECT revision FROM edx_region_warp_meta WHERE singleton=true FOR UPDATE")){if(!r.next())throw new IllegalStateException("Missing warp metadata");}
            try(var q=c.prepareStatement("SELECT actor,name,expected,world,x,y,z,yaw,pitch,result FROM edx_region_warp_edit WHERE id=?")) {
                q.setObject(1,edit.id());try(var r=q.executeQuery()){if(r.next()) {
                    var old=new Edit(edit.id(),r.getObject(1,UUID.class),r.getString(2),r.getObject(3,UUID.class),r.getString(4)==null?null:new RegionalSettings.Point(r.getString(4),r.getDouble(5),r.getDouble(6),r.getDouble(7),r.getFloat(8),r.getFloat(9)));
                    if(!old.equals(edit))throw new IllegalStateException("Warp edit ID conflict");
                    return Result.valueOf(r.getString(10));
                }}
            }
            var current=find(c,edit.name());Result result;
            if(!Objects.equals(edit.expected(),current.map(Warp::revision).orElse(null)))result=Result.STALE;
            else if(edit.point()!=null&&current.isEmpty()&&count(c)>=MAX_WARPS)result=Result.LIMIT;
            else {
                if(edit.point()==null)try(var q=c.prepareStatement("DELETE FROM edx_region_warp WHERE name=?")){q.setString(1,edit.name());q.executeUpdate();}
                else try(var q=c.prepareStatement("INSERT INTO edx_region_warp(name,revision,world,x,y,z,yaw,pitch) VALUES(?,?,?,?,?,?,?,?) ON CONFLICT(name) DO UPDATE SET revision=EXCLUDED.revision,world=EXCLUDED.world,x=EXCLUDED.x,y=EXCLUDED.y,z=EXCLUDED.z,yaw=EXCLUDED.yaw,pitch=EXCLUDED.pitch")) {
                    q.setString(1,edit.name());q.setObject(2,UUID.randomUUID());point(q,3,edit.point());q.executeUpdate();
                }
                try(var s=c.createStatement()){s.executeUpdate("UPDATE edx_region_warp_meta SET revision=revision+1 WHERE singleton=true");}
                result=edit.point()==null?Result.DELETED:Result.SAVED;
            }
            try(var q=c.prepareStatement("INSERT INTO edx_region_warp_edit(id,actor,session_id,token,name,expected,world,x,y,z,yaw,pitch,result) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
                q.setObject(1,edit.id());q.setObject(2,edit.actor());q.setObject(3,authority.sessionId());q.setLong(4,authority.fencingToken());q.setString(5,edit.name());q.setObject(6,edit.expected());point(q,7,edit.point());q.setString(13,result.name());q.executeUpdate();
            } return result;
        });
    }
    private static int count(Connection c)throws SQLException {try(var s=c.createStatement();var r=s.executeQuery("SELECT COUNT(*) FROM edx_region_warp")){r.next();return r.getInt(1);}}
    private static void point(PreparedStatement q,int start,RegionalSettings.Point p)throws SQLException {
        q.setString(start,p==null?null:p.worldId());q.setObject(start+1,p==null?null:p.x());q.setObject(start+2,p==null?null:p.y());q.setObject(start+3,p==null?null:p.z());q.setObject(start+4,p==null?null:p.yaw());q.setObject(start+5,p==null?null:p.pitch());
    }
}
