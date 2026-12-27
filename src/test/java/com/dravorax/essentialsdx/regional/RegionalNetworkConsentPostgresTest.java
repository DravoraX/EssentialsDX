package com.dravorax.essentialsdx.regional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.dravora.multiregion.api.DravoraMultiRegionApi;
import com.dravora.multiregion.api.network.TeleportRequest;
import com.dravora.multiregion.api.network.TeleportRequestKind;
import com.dravora.multiregion.api.player.FencedPlayerWrite;
import com.dravora.multiregion.api.player.PlayerAuthorityService;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

@EnabledIfEnvironmentVariable(named = "EDX_TEST_POSTGRES_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:55439/edx_test.*")
class RegionalNetworkConsentPostgresTest {
    @Test void exactInvitationIsClaimedOnceEvenAcrossTwoWorkerPools() throws Exception {
        String url = isolated();
        var fixture = new Fixture();
        try (var left = new RegionalLedger(url, "edxtest", ""); var right = new RegionalLedger(url, "edxtest", "");
             var leftWrites = new PlayerWriteQueue(); var rightWrites = new PlayerWriteQueue()) {
            var target = new RegionalNetworkConsent(fixture.api, left, leftWrites);
            var otherWorker = new RegionalNetworkConsent(fixture.api, right, rightWrites);
            var exact = fixture.request(UUID.randomUUID(), TeleportRequestKind.TPA, Instant.now().plusSeconds(60));
            var replacement = fixture.request(UUID.randomUUID(), TeleportRequestKind.TPAHERE, exact.expires());
            var changedDirection = fixture.request(exact.id(), TeleportRequestKind.TPAHERE, exact.expires());
            assertTrue(result(target.approve(exact, fixture.targetAuthority)));
            assertFalse(result(otherWorker.approve(exact, fixture.targetAuthority)));
            assertFalse(result(otherWorker.claim(replacement, fixture.targetAuthority)));
            assertFalse(result(otherWorker.claim(changedDirection, fixture.targetAuthority)));

            var a = target.claim(exact, fixture.senderAuthority);
            var b = otherWorker.claim(exact, fixture.senderAuthority);
            assertNotEquals(result(a), result(b));
            assertFalse(result(otherWorker.claim(exact, fixture.senderAuthority)));
            assertFalse(result(target.approve(exact, fixture.targetAuthority)));
        }
    }

    @Test void expiredOrSupersededConsentCannotMoveAnyPlayer() throws Exception {
        var fixture = new Fixture();
        try (var ledger = new RegionalLedger(isolated(), "edxtest", ""); var writes = new PlayerWriteQueue()) {
            var consent = new RegionalNetworkConsent(fixture.api, ledger, writes);
            var expired = fixture.request(UUID.randomUUID(), TeleportRequestKind.TPA, Instant.now().minusSeconds(1));
            assertFalse(result(consent.approve(expired, fixture.targetAuthority)));
            assertFalse(result(consent.claim(expired, fixture.senderAuthority)));
            var exact = fixture.request(UUID.randomUUID(), TeleportRequestKind.TPA, Instant.now().plusSeconds(60));
            assertTrue(result(consent.approve(exact, fixture.targetAuthority)));
            var newOwner = new FencedPlayerWrite(UUID.randomUUID(), "sa-worker", "sa", 12, 2);
            assertTrue(ledger.begin(fixture.target, UUID.randomUUID(), newOwner, "SPAWN", "sa", "sa-overworld", 0, 30));
            assertFalse(result(consent.claim(exact, fixture.senderAuthority)));
        }
    }

    private static boolean result(CompletionStage<Boolean> stage) throws Exception {
        return stage.toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    private static String isolated() throws Exception {
        String url = System.getenv("EDX_TEST_POSTGRES_URL");
        String schema = "edx_tpa_approval_test_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = DriverManager.getConnection(url, "edxtest", ""); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA " + schema);
        }
        return url + (url.contains("?") ? "&" : "?") + "currentSchema=" + schema;
    }

    private static final class Fixture {
        final UUID sender = UUID.randomUUID();
        final UUID target = UUID.randomUUID();
        final FencedPlayerWrite senderAuthority = new FencedPlayerWrite(UUID.randomUUID(), "eu-worker", "eu", 4, 1);
        final FencedPlayerWrite targetAuthority = new FencedPlayerWrite(UUID.randomUUID(), "sa-worker", "sa", 11, 1);
        final DravoraMultiRegionApi api = mock(DravoraMultiRegionApi.class);

        Fixture() {
            var authority = mock(PlayerAuthorityService.class);
            when(api.authority()).thenReturn(authority);
            when(authority.currentWrite(sender)).thenReturn(Optional.of(senderAuthority));
            when(authority.currentWrite(target)).thenReturn(Optional.of(targetAuthority));
        }

        TeleportRequest request(UUID id, TeleportRequestKind kind, Instant expires) {
            return new TeleportRequest(id, kind, sender, "Sender", "eu-worker", target, "Target", "sa-worker",
                    "essentialsdx", expires.minusSeconds(60), expires);
        }
    }
}
