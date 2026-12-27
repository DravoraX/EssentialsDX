package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.player.*;
import java.nio.ByteBuffer;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.function.Predicate;

/** No global state is copied over a newer database value. Only a versioned
 * transfer marker travels; restore atomically adopts authority and deduplicates.
 * The shared FIFO makes capture wait behind ALL our earlier player writes. */
final class RegionalContributor implements PlayerDataContributor {
    private static final long MAGIC = 0x4544585245473031L;
    private final PlayerWriteQueue writes;
    private final RegionalLedger ledger;
    private final java.util.function.Consumer<UUID> retireSession;
    private final Runnable storageFailed;
    private final Predicate<UUID> allowedToCapture;
    RegionalContributor(PlayerWriteQueue writes, RegionalLedger ledger, java.util.function.Consumer<UUID> retireSession) {
        this(writes, ledger, retireSession, () -> { });
    }
    RegionalContributor(PlayerWriteQueue writes, RegionalLedger ledger, java.util.function.Consumer<UUID> retireSession, Runnable storageFailed) {
        this(writes, ledger, retireSession, storageFailed, player -> true);
    }
    RegionalContributor(PlayerWriteQueue writes, RegionalLedger ledger, java.util.function.Consumer<UUID> retireSession,
                        Runnable storageFailed, Predicate<UUID> allowedToCapture) {
        this.writes = writes; this.ledger = ledger; this.retireSession = retireSession; this.storageFailed = storageFailed;
        this.allowedToCapture = allowedToCapture;
    }
    @Override public String namespace() { return "essentialsdx.regional"; }
    @Override public int schemaVersion() { return 1; }
    @Override public CompletionStage<ByteBuffer> capture(UUID player, UUID transfer) {
        return writes.submit(player, () -> {
            try {
                if (!allowedToCapture.test(player)) throw new TransferRestricted();
            } finally {
                // Check the live session before retiring it, even if capture will be refused.
                retireSession.accept(player);
            }
            ledger.barrier();
            return marker(player, transfer);
        }).whenComplete((value, error) -> {
            if (error != null && !(error instanceof TransferRestricted)) storageFailed.run();
        });
    }
    static final class TransferRestricted extends IllegalStateException {
        @java.io.Serial private static final long serialVersionUID = 1L;
        TransferRestricted() { super("A saved player restriction or unresolved sale blocks this transfer."); }
        TransferRestricted(String reason) { super(reason); }
    }
    static ByteBuffer marker(UUID player, UUID transfer) {
        return ByteBuffer.allocate(40).putLong(MAGIC).putLong(player.getMostSignificantBits()).putLong(player.getLeastSignificantBits())
                .putLong(transfer.getMostSignificantBits()).putLong(transfer.getLeastSignificantBits()).flip().asReadOnlyBuffer();
    }
    @Override public CompletionStage<Void> restore(UUID player, PlayerDataRestoreContext context, int schema, ByteBuffer payload) {
        try { validate(player, context.transferId(), schema, payload); }
        catch (RuntimeException error) { return CompletableFuture.failedFuture(error); }
        return writes.<Void>submit(player, () -> { ledger.restore(player, context); return null; })
                .whenComplete((value, error) -> { if (error != null) storageFailed.run(); });
    }
    static void validate(UUID player, UUID transfer, int schema, ByteBuffer payload) {
        if (schema != 1 || payload == null || payload.remaining() != 40) throw new IllegalArgumentException("Unsupported or corrupt regional marker");
        var copy = payload.asReadOnlyBuffer();
        if (copy.getLong() != MAGIC || !new UUID(copy.getLong(), copy.getLong()).equals(player) || !new UUID(copy.getLong(), copy.getLong()).equals(transfer))
            throw new IllegalArgumentException("Regional marker identity mismatch");
    }
}
