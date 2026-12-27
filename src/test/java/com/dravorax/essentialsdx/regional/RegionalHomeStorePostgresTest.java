package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import com.dravora.multiregion.api.player.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named="EDX_TEST_POSTGRES_URL",matches="jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class RegionalHomeStorePostgresTest {
    private String isolated()throws Exception {String url=System.getenv("EDX_TEST_POSTGRES_URL"),schema="edx_home_test_"+UUID.randomUUID().toString().replace("-","");try(var c=DriverManager.getConnection(url,"edxtest","");var s=c.createStatement()){s.execute("CREATE SCHEMA "+schema);}return url+(url.contains("?")?"&":"?")+"currentSchema="+schema;}
    private static FencedPlayerWrite owner(UUID session,long token){return new FencedPlayerWrite(session,"eu-survival","eu",token,0);}
    private static final RegionalSettings.Point POINT=new RegionalSettings.Point("survival",8.5,65,8.5,44.5f,-10.25f);
    private static RegionalHomeStore.Edit set(UUID player,String name,UUID expected){return new RegionalHomeStore.Edit(UUID.randomUUID(),player,RegionalHomeStore.Action.SET,name,null,expected,POINT);}
    @Test void sharedEditsAreIdempotentAndTransferRestoreDoesNotOverwriteHomes()throws Exception {
        String url=isolated();UUID player=UUID.randomUUID(),session=UUID.randomUUID();
        try(var a=new RegionalLedger(url,"edxtest","");var b=new RegionalLedger(url,"edxtest","");var queue=new PlayerWriteQueue()) {
            var first=new RegionalHomeStore(a);var second=new RegionalHomeStore(b);var edit=set(player,"Castle",null);var old=owner(session,5);
            assertEquals(RegionalHomeStore.Result.SAVED,queue.submit(player,()->first.apply(edit,old,5)).get(5,TimeUnit.SECONDS));
            var captured=new RegionalContributor(queue,a,id->{}).capture(player,UUID.randomUUID());var payload=captured.toCompletableFuture().get(5,TimeUnit.SECONDS);
            UUID transfer=new UUID(payload.getLong(24),payload.getLong(32));var context=new PlayerDataRestoreContext(transfer,UUID.randomUUID(),"sa-worker","sa",1,6);
            var targetContributor=new RegionalContributor(queue,b,id->{});
            targetContributor.restore(player,context,1,payload).toCompletableFuture().get(5,TimeUnit.SECONDS);targetContributor.restore(player,context,1,payload).toCompletableFuture().get(5,TimeUnit.SECONDS);
            assertEquals(1,second.list(player).size());var home=second.find(player,"CASTLE").orElseThrow();assertEquals(POINT,home.point());
            assertThrows(IllegalStateException.class,()->first.apply(set(player,"bad",null),old,5));
            assertEquals(RegionalHomeStore.Result.SAVED,second.apply(edit,context.authority(),0));assertEquals(home.revision(),second.find(player,"castle").orElseThrow().revision());
            var rename=new RegionalHomeStore.Edit(UUID.randomUUID(),player,RegionalHomeStore.Action.RENAME,"castle","base",home.revision(),null);
            assertEquals(RegionalHomeStore.Result.RENAMED,second.apply(rename,context.authority(),5));assertEquals(POINT,first.find(player,"base").orElseThrow().point());
            assertEquals(RegionalHomeStore.Result.SAVED,second.apply(edit,context.authority(),5));assertTrue(first.find(player,"castle").isEmpty());
        }
        try(var reopened=new RegionalLedger(url,"edxtest","")){assertEquals(POINT,new RegionalHomeStore(reopened).find(player,"base").orElseThrow().point());}
    }
    @Test void staleDeleteCannotRemoveARecreatedHomeAndRenameConflictPreservesBoth()throws Exception {
        try(var ledger=new RegionalLedger(isolated(),"edxtest","")) {
            var store=new RegionalHomeStore(ledger);UUID player=UUID.randomUUID();var authority=owner(UUID.randomUUID(),1);
            store.apply(set(player,"one",null),authority,5);var old=store.find(player,"one").orElseThrow();
            var deletion=new RegionalHomeStore.Edit(UUID.randomUUID(),player,RegionalHomeStore.Action.DELETE,"one",null,old.revision(),null);
            assertEquals(RegionalHomeStore.Result.DELETED,store.apply(deletion,authority,5));store.apply(set(player,"one",null),authority,5);
            var fresh=store.find(player,"one").orElseThrow();assertNotEquals(old.revision(),fresh.revision());
            assertEquals(RegionalHomeStore.Result.STALE,store.apply(new RegionalHomeStore.Edit(UUID.randomUUID(),player,RegionalHomeStore.Action.DELETE,"one",null,old.revision(),null),authority,5));
            store.apply(set(player,"two",null),authority,5);
            assertEquals(RegionalHomeStore.Result.CONFLICT,store.apply(new RegionalHomeStore.Edit(UUID.randomUUID(),player,RegionalHomeStore.Action.RENAME,"one","two",fresh.revision(),null),authority,5));
            assertEquals(2,store.list(player).size());assertEquals(fresh,store.find(player,"one").orElseThrow());
        }
    }
    @Test void concurrentWorkersCannotExceedTheAllowance()throws Exception {
        String url=isolated();UUID player=UUID.randomUUID();var authority=owner(UUID.randomUUID(),1);
        try(var a=new RegionalLedger(url,"edxtest","");var b=new RegionalLedger(url,"edxtest","");var workers=Executors.newVirtualThreadPerTaskExecutor()){
            var one=new RegionalHomeStore(a);var two=new RegionalHomeStore(b);var start=new CountDownLatch(1);var pending=new ArrayList<Future<RegionalHomeStore.Result>>();
            for(int i=0;i<20;i++){int n=i;var store=i%2==0?one:two;pending.add(workers.submit(()->{start.await();return store.apply(set(player,"h"+n,null),authority,2);}));}
            start.countDown();int saved=0,limited=0;for(var task:pending){var result=task.get(20,TimeUnit.SECONDS);if(result==RegionalHomeStore.Result.SAVED)saved++;else if(result==RegionalHomeStore.Result.LIMIT)limited++;}
            assertEquals(2,saved);assertEquals(18,limited);assertEquals(2,two.list(player).size());
        }
    }
    @Test void reusedOperationWithDifferentDataAndWrongSessionRollBack()throws Exception {
        String url=isolated();try(var ledger=new RegionalLedger(url,"edxtest","")){
            var store=new RegionalHomeStore(ledger);UUID player=UUID.randomUUID(),session=UUID.randomUUID();var authority=owner(session,4);var edit=set(player,"one",null);
            store.apply(edit,authority,5);
            assertThrows(IllegalStateException.class,()->store.apply(new RegionalHomeStore.Edit(edit.id(),player,RegionalHomeStore.Action.SET,"two",null,null,POINT),authority,5));
            assertThrows(IllegalStateException.class,()->store.apply(set(player,"two",null),owner(UUID.randomUUID(),4),5));
            assertEquals(List.of("one"),store.list(player).stream().map(RegionalHomeStore.Home::name).toList());
        }
    }
    @Test void newerSchemaIsRejectedWithoutChangingSavedData()throws Exception {
        String url=isolated();try(var ledger=new RegionalLedger(url,"edxtest","")){
            var store=new RegionalHomeStore(ledger);UUID player=UUID.randomUUID();store.apply(set(player,"one",null),owner(UUID.randomUUID(),1),5);
            try(var c=DriverManager.getConnection(url,"edxtest","");var s=c.createStatement()){s.executeUpdate("UPDATE edx_region_home_schema SET version=99");}
            assertThrows(IllegalStateException.class,()->new RegionalHomeStore(ledger));assertEquals(1,store.list(player).size());
            try(var c=DriverManager.getConnection(url,"edxtest","");var s=c.createStatement();var r=s.executeQuery("SELECT version FROM edx_region_home_schema")){assertTrue(r.next());assertEquals(99,r.getInt(1));}
        }
    }

    @Test void iconMigratesLegacyRowsAndSharesReviewedEditsAcrossWorkers() throws Exception {
        String url = isolated();
        UUID player = UUID.randomUUID();
        var authority = owner(UUID.randomUUID(), 1);
        var create = set(player, "base", null);
        try (var ledger = new RegionalLedger(url, "edxtest", "")) {
            var store = new RegionalHomeStore(ledger);
            assertEquals(RegionalHomeStore.Result.SAVED, store.apply(create, authority, 5));
        }
        // Simulate the precise pre-icon schema in this disposable test database.
        try (var c = DriverManager.getConnection(url, "edxtest", ""); var s = c.createStatement()) {
            s.executeUpdate("ALTER TABLE edx_region_home DROP COLUMN icon");
            s.executeUpdate("ALTER TABLE edx_region_home_edit DROP COLUMN icon");
        }
        try (var left = new RegionalLedger(url, "edxtest", ""); var right = new RegionalLedger(url, "edxtest", "")) {
            var first = new RegionalHomeStore(left);
            var second = new RegionalHomeStore(right);
            var home = first.find(player, "base").orElseThrow();
            assertNull(home.icon());
            assertEquals(RegionalHomeStore.Result.SAVED, second.apply(create, authority, 5));

            var id = UUID.randomUUID();
            var choose = new RegionalHomeStore.Edit(id, player, RegionalHomeStore.Action.ICON,
                    "base", null, home.revision(), null, "COMPASS");
            assertEquals(RegionalHomeStore.Result.ICON_SAVED, first.apply(choose, authority, 5));
            var saved = second.find(player, "base").orElseThrow();
            assertEquals("COMPASS", saved.icon());
            assertEquals(home.point(), saved.point());
            assertNotEquals(home.revision(), saved.revision());
            assertEquals(RegionalHomeStore.Result.ICON_SAVED, second.apply(choose, authority, 5));
            assertEquals(saved, first.find(player, "base").orElseThrow());
            assertThrows(IllegalStateException.class, () -> second.apply(new RegionalHomeStore.Edit(id, player,
                    RegionalHomeStore.Action.ICON, "base", null, home.revision(), null, "CHEST"), authority, 5));
            assertEquals(RegionalHomeStore.Result.STALE, second.apply(new RegionalHomeStore.Edit(UUID.randomUUID(), player,
                    RegionalHomeStore.Action.ICON, "base", null, home.revision(), null, null), authority, 5));

            assertEquals(RegionalHomeStore.Result.SAVED, first.apply(set(player, "base", saved.revision()), authority, 5));
            saved = second.find(player, "base").orElseThrow();
            assertEquals("COMPASS", saved.icon());
            assertEquals(RegionalHomeStore.Result.RENAMED, first.apply(new RegionalHomeStore.Edit(UUID.randomUUID(), player,
                    RegionalHomeStore.Action.RENAME, "base", "new", saved.revision(), null), authority, 5));
            var renamed = second.find(player, "new").orElseThrow();
            assertEquals("COMPASS", renamed.icon());
            assertEquals(RegionalHomeStore.Result.ICON_SAVED, first.apply(new RegionalHomeStore.Edit(UUID.randomUUID(), player,
                    RegionalHomeStore.Action.ICON, "new", null, renamed.revision(), null, null), authority, 5));
            assertNull(second.find(player, "new").orElseThrow().icon());
        }
    }
}
