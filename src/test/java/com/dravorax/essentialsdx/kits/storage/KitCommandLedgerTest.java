package com.dravorax.essentialsdx.kits.storage;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KitCommandLedgerTest {
    @TempDir Path root;
    private final UUID player = UUID.randomUUID();
    private String grant(KitLedger ledger) throws Exception {
        return ledger.prepareGrant(player,"starter",1000,0,List.of(new KitLedger.Payload(0,new byte[]{1})),216,
                List.of(new KitLedger.CommandReward("PLAYER","minecraft:help")));
    }
    @Test void commitQueuesCommandsAtomicallyAndReservationIsSingleUse() throws Exception {
        try (var ledger = new KitLedger(root.resolve("kits.sqlite"))) {
            String grant = grant(ledger); assertTrue(ledger.commandRewards(player,"PENDING").isEmpty());
            ledger.commitPrepared(grant); ledger.commitPrepared(grant);
            var reward = ledger.commandRewards(player,"PENDING").getFirst(); assertEquals(grant,reward.operation());
            assertTrue(ledger.reserveCommand(reward.id())); assertFalse(ledger.reserveCommand(reward.id()));
            ledger.finishCommand(reward.id(),true,"Dispatch returned true");
            assertFalse(ledger.reserveCommand(reward.id())); assertEquals(1,ledger.commandRewards(player,"COMPLETE").size());
        }
    }
    @Test void restartPreservesPendingButQuarantinesUncertainDispatchAndDoesNotReplay() throws Exception {
        Path file = root.resolve("kits.sqlite"); String uncertain;
        try (var ledger = new KitLedger(file)) {
            String first=grant(ledger); ledger.commitPrepared(first);
            uncertain=ledger.commandRewards(player,"PENDING").getFirst().id(); ledger.reserveCommand(uncertain);
            String second=grant(ledger); ledger.commitPrepared(second);
        }
        try (var ledger = new KitLedger(file)) {
            assertEquals(1,ledger.commandRewards(player,"PENDING").size()); assertEquals(uncertain,ledger.commandRewards(player,"REVIEW").getFirst().id());
            assertFalse(ledger.reserveCommand(uncertain)); ledger.discardReview(uncertain,"Owner","External effects reviewed; no replay");
            assertTrue(ledger.commandRewards(player,"REVIEW").isEmpty()); assertFalse(ledger.reserveCommand(uncertain));
        }
    }
    @Test void cancellationNeverDispatchesAndFailedDispatchRequiresReview() throws Exception {
        try (var ledger = new KitLedger(root.resolve("kits.sqlite"))) {
            String first=grant(ledger); ledger.cancelPrepared(first); assertTrue(ledger.commandRewards(player,"PENDING").isEmpty());
            String second=grant(ledger); ledger.commitPrepared(second); var reward=ledger.commandRewards(player,"PENDING").getFirst();
            ledger.reserveCommand(reward.id()); ledger.finishCommand(reward.id(),false,"Command returned false");
            assertEquals(1,ledger.commandRewards(player,"REVIEW").size()); assertFalse(ledger.reserveCommand(reward.id()));
        }
    }
    @Test void invalidModesAndUnboundedPayloadsAreRejected() throws Exception {
        assertThrows(IllegalArgumentException.class,()->new KitLedger.CommandReward("OP","minecraft:op user"));
        assertThrows(IllegalArgumentException.class,()->new KitLedger.CommandReward("PLAYER","help\nstop"));
        assertThrows(IllegalArgumentException.class,()->new KitLedger.CommandReward("PLAYER","/help"));
        try(var ledger=new KitLedger(root.resolve("kits.sqlite"))) {
            assertThrows(IllegalArgumentException.class,()->ledger.prepareGrant(player,"starter",1000,0,List.of(new KitLedger.Payload(0,new byte[]{1})),216,
                    Collections.nCopies(17,new KitLedger.CommandReward("PLAYER","help"))));
        }
    }

    @Test void liveGrantReviewShowsRewardsAndDiscardReleasesTheirCapacityWithoutReplay() throws Exception {
        var commands = Collections.nCopies(16, new KitLedger.CommandReward("PLAYER", "minecraft:help"));
        var ids = new ArrayList<String>();
        Path file = root.resolve("kits.sqlite");
        try (var ledger = new KitLedger(file)) {
            for (int cycle = 0; cycle < 5; cycle++) {
                String grant = ledger.prepareGrant(player, "starter", 1000, 0,
                        List.of(new KitLedger.Payload(0, new byte[] {1})), 216, commands);
                ledger.markReview(grant, "Unknown payment outcome");
                ledger.markReview(grant, "Repeated notification");
                var reviews = ledger.commandRewards(player, "REVIEW");
                assertEquals(16, reviews.size());
                reviews.forEach(command -> ids.add(command.id()));
                ledger.discardReview(grant, "Auditor", "Compensated after checking payment record");
                assertTrue(ledger.reviews(player, 100).isEmpty());
                assertTrue(ledger.commandRewards(player, "REVIEW").isEmpty());
                assertTrue(ledger.commandRewards(player, "PENDING").isEmpty());
                assertEquals(0, ledger.snapshot(player).reviewItems());
                for (String id : ids) assertFalse(ledger.reserveCommand(id));
            }
        }
        try (var ledger = new KitLedger(file)) {
            assertTrue(ledger.commandRewards(player, "REVIEW").isEmpty());
            assertTrue(ledger.commandRewards(player, "PENDING").isEmpty());
            for (String id : ids) assertFalse(ledger.reserveCommand(id));
            assertDoesNotThrow(() -> grant(ledger));
        }
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + file);
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT COUNT(*) FROM kit_command_rewards WHERE status='DISCARDED' AND note LIKE '%Auditor%' AND note LIKE '%Compensated%'")) {
            assertTrue(rows.next()); assertEquals(80, rows.getInt(1));
        }
    }

    @Test void parentDiscardDoesNotOverwriteSeparateCommandResolutionOrOtherGrants() throws Exception {
        try (var ledger = new KitLedger(root.resolve("kits.sqlite"))) {
            String pending = grant(ledger); ledger.commitPrepared(pending);
            String pendingId = ledger.commandRewards(player, "PENDING").getFirst().id();
            String reviewed = ledger.prepareGrant(player, "reviewed", 1000, 500,
                    List.of(new KitLedger.Payload(0, new byte[] {1})), 216,
                    Collections.nCopies(2, new KitLedger.CommandReward("PLAYER", "minecraft:help")));
            ledger.markReview(reviewed, "Payment outcome uncertain");
            var commands = ledger.commandRewards(player, "REVIEW");
            assertEquals(2, commands.size());
            ledger.discardReview(commands.getFirst().id(), "FirstStaff", "Separate command decision");
            ledger.discardReview(reviewed, "SecondStaff", "Parent decision");
            assertTrue(ledger.commandRewards(player, "REVIEW").isEmpty());
            assertEquals(List.of(pendingId), ledger.commandRewards(player, "PENDING").stream().map(KitLedger.PendingCommand::id).toList());
            assertEquals(1500, ledger.cooldownUntil(player, "reviewed"));
            try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + root.resolve("kits.sqlite"));
                 var statement = connection.prepareStatement("SELECT note FROM kit_command_rewards WHERE id=?")) {
                statement.setString(1, commands.getFirst().id());
                try (var row = statement.executeQuery()) {
                    assertTrue(row.next()); assertTrue(row.getString(1).contains("FirstStaff"));
                    assertFalse(row.getString(1).contains("SecondStaff"));
                }
            }
        }
    }

    @Test void legacyDiscardedParentsReleaseHiddenReservationsOnStartupWithoutReplaying() throws Exception {
        Path file = root.resolve("kits.sqlite");
        String orphan;
        try (var ledger = new KitLedger(file)) {
            orphan = grant(ledger);
            ledger.markReview(orphan, "Unknown payment");
            ledger.discardReview(orphan, "LegacyOwner", "Resolved externally");
        }
        // Model beta.2's persisted bug, including HELD records and a record that
        // an earlier startup had already promoted to REVIEW.
        for (String status : List.of("HELD", "REVIEW")) {
            try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + file);
                 var statement = connection.prepareStatement("UPDATE kit_command_rewards SET status=? WHERE operation=?")) {
                statement.setString(1, status); statement.setString(2, orphan); statement.executeUpdate();
            }
            try (var ledger = new KitLedger(file)) {
                assertTrue(ledger.commandRewards(player, "REVIEW").isEmpty());
                assertTrue(ledger.commandRewards(player, "PENDING").isEmpty());
                assertTrue(ledger.reviews(player, 100).isEmpty());
                assertEquals(0, ledger.snapshot(player).reviewItems());
            }
        }
    }

    @Test void failureToDiscardRewardsRollsBackParentAndItemsTogether() throws Exception {
        Path file = root.resolve("kits.sqlite");
        try (var ledger = new KitLedger(file)) {
            String grant = grant(ledger); ledger.markReview(grant, "Unknown payment");
            try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + file);
                 var statement = connection.createStatement()) {
                statement.execute("CREATE TRIGGER fail_reward_discard BEFORE UPDATE ON kit_command_rewards WHEN NEW.status='DISCARDED' BEGIN SELECT RAISE(ABORT,'injected storage failure'); END");
            }
            assertThrows(java.sql.SQLException.class, () -> ledger.discardReview(grant, "Staff", "Resolution"));
            assertEquals(1, ledger.reviews(player, 100).size());
            assertEquals(1, ledger.reviewItems(grant).size());
            assertEquals(1, ledger.commandRewards(player, "REVIEW").size());
        }
    }
}
