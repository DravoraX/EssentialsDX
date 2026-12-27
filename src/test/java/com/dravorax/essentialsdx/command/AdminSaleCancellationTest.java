package com.dravorax.essentialsdx.command;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.dravorax.essentialsdx.EssentialsDxPlugin;
import com.dravorax.essentialsdx.economy.SqlEconomyLedger;
import com.dravorax.essentialsdx.messaging.MessageService;
import com.dravorax.essentialsdx.platform.PlatformScheduler;
import java.math.BigDecimal;
import java.util.*;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AdminSaleCancellationTest {
    final UUID id = UUID.randomUUID();
    final CommandSender sender = mock(CommandSender.class);
    final MessageService messages = mock(MessageService.class);
    final SqlEconomyLedger ledger = mock(SqlEconomyLedger.class);
    final Deque<Runnable> workers = new ArrayDeque<>();
    PlatformScheduler scheduler;
    AdminCommands commands;
    @BeforeEach void setup() {
        var plugin = mock(EssentialsDxPlugin.class);
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getLogger("cancel-test"));
        when(sender.getName()).thenReturn("CONSOLE"); when(sender.hasPermission(anyString())).thenReturn(true);
        scheduler = mock(PlatformScheduler.class);
        doAnswer(call -> { workers.add(call.getArgument(0)); return null; }).when(scheduler).runAsync(any());
        doAnswer(call -> { workers.add(call.getArgument(0)); return null; }).when(scheduler).runAsync(any(), any());
        doAnswer(call -> { call.<Runnable>getArgument(0).run(); return null; }).when(scheduler).runGlobal(any(), any());
        doAnswer(call -> { call.<Runnable>getArgument(0).run(); return null; }).when(scheduler).runGlobal(any());
        when(ledger.findSale(id)).thenReturn(Optional.of(row("PREPARED")));
        when(ledger.cancelPreparedSale(eq(id), any())).thenReturn(true);
        commands = new AdminCommands(plugin, null, null, scheduler, null, null, null, null, null,
                messages, null, null, null, ledger);
    }
    SqlEconomyLedger.SaleRecord row(String state) {
        return new SqlEconomyLedger.SaleRecord(id, UUID.randomUUID(), "Seller", "items: []", BigDecimal.TEN, state);
    }
    void run(String action, boolean confirm) {
        commands.execute(new CommandContext(sender, "edx", confirm
                ? new String[]{"storage", action, id.toString(), "confirm"}
                : new String[]{"storage", action, id.toString()}, messages));
        while (!workers.isEmpty()) workers.remove().run();
    }
    @Test void previewThenExactConfirmationRecordsCapturedActor() {
        run("cancel", false); verify(ledger, never()).cancelPreparedSale(any(), any());
        run("cancel", true); verify(ledger).cancelPreparedSale(id, new SqlEconomyLedger.RecoveryActor(new UUID(0,0), "CONSOLE"));
        run("cancel", true); verify(ledger, times(1)).cancelPreparedSale(any(), any());
    }
    @Test void confirmationWithoutReviewDoesNothing() {
        run("cancel", true); verify(ledger, never()).cancelPreparedSale(any(), any());
    }
    @Test void storagePermissionDoesNotImplyCancellationPermission() {
        when(sender.hasPermission("essentialsdx.admin.storage.cancel")).thenReturn(false);
        run("cancel", false); verifyNoInteractions(ledger); verify(messages).send(sender, "error.no-permission");
    }
    @Test void permissionRevocationAfterPreviewDoesNotCancel() {
        run("cancel", false); when(sender.hasPermission("essentialsdx.admin.storage.cancel")).thenReturn(false);
        run("cancel", true); verify(ledger, never()).cancelPreparedSale(any(), any());
    }
    @Test void advancedSaleAfterReviewCannotBeCancelled() {
        run("cancel", false); when(ledger.findSale(id)).thenReturn(Optional.of(row("DEBIT_INTENT")));
        run("cancel", true); verify(ledger, never()).cancelPreparedSale(any(), any());
    }
    @Test void cancellationReviewCannotAuthorizeCreditRecovery() {
        run("cancel", false); when(ledger.findSale(id)).thenReturn(Optional.of(row("ITEMS_SAVED")));
        run("recover", true); verify(ledger, never()).completeSale(any(), any(), any(), any());
    }
    @Test void recoveryReviewCannotAuthorizeCancellation() {
        when(ledger.findSale(id)).thenReturn(Optional.of(row("ITEMS_SAVED"))); run("recover", false);
        when(ledger.findSale(id)).thenReturn(Optional.of(row("PREPARED"))); run("cancel", true);
        verify(ledger, never()).cancelPreparedSale(any(), any());
    }
    @Test void cancellationPermissionIsRecheckedImmediatelyBeforeTheLedgerMutation() {
        run("cancel", false); var queries = new java.util.concurrent.atomic.AtomicInteger();
        when(sender.hasPermission("essentialsdx.admin.storage.cancel")).thenAnswer(call -> queries.incrementAndGet() < 3);
        run("cancel", true); verify(ledger, never()).cancelPreparedSale(any(), any());
        org.junit.jupiter.api.Assertions.assertEquals(3, queries.get());
    }
    @Test void repeatedActorRequestsAdmitOnlyOneWorkerAndReleaseAfterCompletion() {
        var preview = new CommandContext(sender, "edx", new String[]{"storage", "cancel", id.toString()}, messages);
        commands.execute(preview);
        for (int request = 0; request < 20; request++) commands.execute(preview);
        org.junit.jupiter.api.Assertions.assertEquals(1, workers.size()); verifyNoInteractions(ledger);
        verify(messages, times(20)).sendRaw(eq(sender), contains("Another storage action"));
        workers.remove().run(); run("cancel", true); verify(ledger).cancelPreparedSale(eq(id), any());
    }
    @Test void rejectedWorkerReleasesAdmissionWithoutReadingOrCancelling() {
        doAnswer(call -> { call.<Runnable>getArgument(1).run(); return null; }).when(scheduler).runAsync(any(), any());
        run("cancel", false); run("cancel", false); verifyNoInteractions(ledger);
        verify(messages, times(2)).sendRaw(eq(sender), contains("did not start"));
    }
    @Test void throwingSchedulerReleasesAdmissionEvenIfRejectionCallbackAlreadyRan() {
        doAnswer(call -> { call.<Runnable>getArgument(1).run(); throw new java.util.concurrent.RejectedExecutionException(); })
                .when(scheduler).runAsync(any(), any());
        org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.RejectedExecutionException.class, () -> run("cancel", false));
        doAnswer(call -> {workers.add(call.getArgument(0)); return null;}).when(scheduler).runAsync(any(), any());
        run("cancel", false); run("cancel", true); verify(ledger).cancelPreparedSale(eq(id), any());
    }
    @Test void storageFailureReleasesAdmissionForANewReviewedRequest() {
        when(ledger.findSale(id)).thenThrow(new IllegalStateException("test unavailable")); run("cancel", false);
        doReturn(Optional.of(row("PREPARED"))).when(ledger).findSale(id); run("cancel", false); run("cancel", true);
        verify(ledger).cancelPreparedSale(eq(id), any());
    }
}
