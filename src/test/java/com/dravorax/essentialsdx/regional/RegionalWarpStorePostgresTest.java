package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import com.dravora.multiregion.api.player.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named="EDX_TEST_POSTGRES_URL",matches="jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class RegionalWarpStorePostgresTest {
    private static final RegionalSettings.Point POINT=new RegionalSettings.Point("survival",8.5,65,8.5,44.5f,-10.25f);
    private String isolated()throws Exception {String url=System.getenv("EDX_TEST_POSTGRES_URL"),schema="edx_warp_test_"+UUID.randomUUID().toString().replace("-","");try(var c=DriverManager.getConnection(url,"edxtest","");var s=c.createStatement()){s.execute("CREATE SCHEMA "+schema);}return url+(url.contains("?")?"&":"?")+"currentSchema="+schema;}
    private static FencedPlayerWrite authority(UUID session,long token){return new FencedPlayerWrite(session,"eu-survival","eu",token,0);}
    private static RegionalWarpStore.Edit set(UUID actor,String name,UUID expected){return new RegionalWarpStore.Edit(UUID.randomUUID(),actor,name,expected,POINT);}
    @Test void replayAcrossWorkerRestoreNeverOverwritesGlobalWarpOrChangesSequence()throws Exception {
        String url=isolated();UUID actor=UUID.randomUUID(),session=UUID.randomUUID();
        try(var a=new RegionalLedger(url,"edxtest","");var b=new RegionalLedger(url,"edxtest","");var writes=new PlayerWriteQueue()) {
            var one=new RegionalWarpStore(a);var two=new RegionalWarpStore(b);var edit=set(actor,"Shop",null);var old=authority(session,4);
            assertEquals(RegionalWarpStore.Result.SAVED,writes.submit(actor,()->one.apply(edit,old)).get(5,TimeUnit.SECONDS));
            var saved=two.find("shop").orElseThrow();assertEquals(POINT,saved.point());assertEquals(1,two.snapshot().revision());assertTrue(two.changedSince(1).isEmpty());
            UUID transfer=UUID.randomUUID();var marker=new RegionalContributor(writes,a,id->{}).capture(actor,transfer).toCompletableFuture().get(5,TimeUnit.SECONDS);
            var context=new PlayerDataRestoreContext(transfer,UUID.randomUUID(),"sa-worker","sa",1,5);var target=new RegionalContributor(writes,b,id->{});
            target.restore(actor,context,1,marker).toCompletableFuture().get(5,TimeUnit.SECONDS);target.restore(actor,context,1,marker).toCompletableFuture().get(5,TimeUnit.SECONDS);
            assertEquals(saved,two.find("shop").orElseThrow());assertEquals(RegionalWarpStore.Result.SAVED,two.apply(edit,context.authority()));assertEquals(1,two.snapshot().revision());
            assertThrows(IllegalStateException.class,()->one.apply(set(actor,"old",null),old));
        }
        try(var reopen=new RegionalLedger(url,"edxtest","")){assertEquals(POINT,new RegionalWarpStore(reopen).find("SHOP").orElseThrow().point());}
    }
    @Test void differentStaffCannotBothWinTheSameReviewedName()throws Exception {
        String url=isolated();try(var a=new RegionalLedger(url,"edxtest","");var b=new RegionalLedger(url,"edxtest","");var workers=Executors.newVirtualThreadPerTaskExecutor()) {
            var one=new RegionalWarpStore(a);var two=new RegionalWarpStore(b);var start=new CountDownLatch(1);var results=new ArrayList<Future<RegionalWarpStore.Result>>();
            for(int i=0;i<20;i++){var store=i%2==0?one:two;results.add(workers.submit(()->{start.await();return store.apply(set(UUID.randomUUID(),"shared",null),authority(UUID.randomUUID(),1));}));}
            start.countDown();int saved=0,stale=0;for(var task:results){var result=task.get(30,TimeUnit.SECONDS);if(result==RegionalWarpStore.Result.SAVED)saved++;if(result==RegionalWarpStore.Result.STALE)stale++;}
            assertEquals(1,saved);assertEquals(19,stale);assertEquals(1,two.snapshot().revision());assertEquals(1,two.snapshot().warps().size());
        }
    }
    @Test void deleteRecreateAndOtherStaffReplaceInvalidateOldReviews()throws Exception {
        try(var ledger=new RegionalLedger(isolated(),"edxtest","")) {
            var store=new RegionalWarpStore(ledger);UUID actor=UUID.randomUUID();var first=authority(UUID.randomUUID(),1);store.apply(set(actor,"town",null),first);var old=store.find("town").orElseThrow();
            var delete=new RegionalWarpStore.Edit(UUID.randomUUID(),actor,"town",old.revision(),null);assertEquals(RegionalWarpStore.Result.DELETED,store.apply(delete,first));
            UUID other=UUID.randomUUID();var second=authority(UUID.randomUUID(),1);store.apply(set(other,"town",null),second);var recreated=store.find("town").orElseThrow();
            assertNotEquals(old.revision(),recreated.revision());assertEquals(RegionalWarpStore.Result.STALE,store.apply(set(actor,"town",old.revision()),first));
            assertEquals(RegionalWarpStore.Result.STALE,store.apply(new RegionalWarpStore.Edit(UUID.randomUUID(),actor,"town",old.revision(),null),first));
            assertEquals(RegionalWarpStore.Result.DELETED,store.apply(delete,first));assertEquals(recreated,store.find("town").orElseThrow());assertEquals(3,store.snapshot().revision());
        }
    }
    @Test void failedReceiptRollsBackDataFenceAndLibrarySequence()throws Exception {
        String url=isolated();try(var ledger=new RegionalLedger(url,"edxtest","")) {
            var store=new RegionalWarpStore(ledger);UUID actor=UUID.randomUUID();var edit=set(actor,"broken",null);
            try(var c=DriverManager.getConnection(url,"edxtest","");var s=c.createStatement()) {
                s.execute("CREATE FUNCTION refuse_warp_receipt() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'fixture'; END $$");
                s.execute("CREATE TRIGGER refuse_warp_receipt BEFORE INSERT ON edx_region_warp_edit FOR EACH ROW EXECUTE FUNCTION refuse_warp_receipt()");
            }
            assertThrows(IllegalStateException.class,()->store.apply(edit,authority(UUID.randomUUID(),8)));assertTrue(store.find("broken").isEmpty());assertEquals(0,store.snapshot().revision());
            try(var c=DriverManager.getConnection(url,"edxtest","");var s=c.createStatement()) {
                for(String table:List.of("edx_region_authority","edx_region_warp_edit"))try(var r=s.executeQuery("SELECT COUNT(*) FROM "+table)){r.next();assertEquals(0,r.getInt(1));}
                s.execute("DROP TRIGGER refuse_warp_receipt ON edx_region_warp_edit");
            }
            assertEquals(RegionalWarpStore.Result.SAVED,store.apply(edit,authority(UUID.randomUUID(),1)));
        }
    }
    @Test void reusedIdAndWrongSessionAreRejectedWithoutPublishing()throws Exception {
        try(var ledger=new RegionalLedger(isolated(),"edxtest","")) {
            var store=new RegionalWarpStore(ledger);UUID actor=UUID.randomUUID(),session=UUID.randomUUID();var edit=set(actor,"one",null);store.apply(edit,authority(session,4));
            assertThrows(IllegalStateException.class,()->store.apply(new RegionalWarpStore.Edit(edit.id(),actor,"two",null,POINT),authority(session,4)));
            assertThrows(IllegalStateException.class,()->store.apply(set(actor,"two",null),authority(UUID.randomUUID(),4)));
            assertEquals(1,store.snapshot().revision());assertEquals(List.of("one"),store.snapshot().warps().stream().map(RegionalWarpStore.Warp::name).toList());
        }
    }
    @Test void capacityAndNewerSchemaFailClosedWithoutRemovingExistingWarps()throws Exception {
        String url=isolated();try(var ledger=new RegionalLedger(url,"edxtest","")) {
            var store=new RegionalWarpStore(ledger);
            try(var c=DriverManager.getConnection(url,"edxtest","");var s=c.createStatement()) {s.execute("INSERT INTO edx_region_warp(name,revision,world,x,y,z,yaw,pitch) SELECT 'warp'||n,md5(n::text)::uuid,'survival',8.5,65,8.5,0,0 FROM generate_series(1,1000) n");}
            UUID actor=UUID.randomUUID();var owner=authority(UUID.randomUUID(),1);assertEquals(RegionalWarpStore.Result.LIMIT,store.apply(set(actor,"overflow",null),owner));
            var existing=store.find("warp1").orElseThrow();assertEquals(RegionalWarpStore.Result.SAVED,store.apply(set(actor,"warp1",existing.revision()),owner));assertEquals(1000,store.snapshot().warps().size());
            try(var c=DriverManager.getConnection(url,"edxtest","");var s=c.createStatement()){s.executeUpdate("UPDATE edx_region_warp_meta SET schema_version=99");}
            assertThrows(IllegalStateException.class,()->new RegionalWarpStore(ledger));assertEquals(1000,store.snapshot().warps().size());
        }
    }
    @Test void finalRevisionCheckAndTravelIntentShareOneAdmissionTransaction()throws Exception {
        try(var ledger=new RegionalLedger(isolated(),"edxtest","")) {
            var store=new RegionalWarpStore(ledger);UUID staff=UUID.randomUUID(),player=UUID.randomUUID();var staffOwner=authority(UUID.randomUUID(),1);var playerOwner=authority(UUID.randomUUID(),1);
            store.apply(set(staff,"town",null),staffOwner);var first=store.find("town").orElseThrow();UUID op=UUID.randomUUID();assertTrue(ledger.begin(player,op,playerOwner,"WARP","eu","warp",0,30));
            store.apply(set(staff,"town",first.revision()),staffOwner);var fresh=store.find("town").orElseThrow();
            assertFalse(store.submitTravel("town",first.revision(),player,op,playerOwner));assertEquals("READY",ledger.read(op).orElseThrow().state());
            assertTrue(store.submitTravel("town",fresh.revision(),player,op,playerOwner));assertEquals("SUBMITTED",ledger.read(op).orElseThrow().state());
            assertThrows(IllegalStateException.class,()->store.submitTravel("town",fresh.revision(),player,op,authority(UUID.randomUUID(),1)));
        }
    }
}
