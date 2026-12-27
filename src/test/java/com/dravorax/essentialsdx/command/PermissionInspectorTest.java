package com.dravorax.essentialsdx.command;

import static org.junit.jupiter.api.Assertions.*;
import com.dravorax.essentialsdx.module.ModuleManager.Module;
import java.util.Set;
import org.junit.jupiter.api.Test;

class PermissionInspectorTest {
    @Test void ipBansExplainTheirActionAndMaintenanceExplainsUuidAdmission() {
        var access = new CommandRegistry.CommandAccess("banip", "essentialsdx.command.banip", Module.IP_BANS, true, true);
        var report = PermissionInspector.inspect(access, access.permission()::equals, Set.of(), true, true);
        assertTrue(report.stream().anyMatch(f -> !f.passed() && f.explanation().equals("essentialsdx.punish.action.ip_ban")));
        assertTrue(PermissionInspector.conditionalHint("maintenance").contains("UUID"));
        assertTrue(PermissionInspector.conditionalHint("kit").contains("command-rewards.receive"));
    }
    @Test void historyClearingExplainsItsSeparateActionPermission() {
        var access = new CommandRegistry.CommandAccess("clearhistory", "essentialsdx.command.clearhistory", Module.MODERATION, true, true);
        var report = PermissionInspector.inspect(access, access.permission()::equals, Set.of(), false, true);
        assertTrue(report.stream().anyMatch(f -> !f.passed() && f.explanation().equals("essentialsdx.punish.action.archive")));
    }
    @Test void automaticTpaExplainsTheAdditionalBasePermission() {
        var access = new CommandRegistry.CommandAccess("tpaauto", "essentialsdx.command.tpaauto", Module.TELEPORT, true, true);
        var report = PermissionInspector.inspect(access, access.permission()::equals, Set.of(), false, true);
        assertTrue(report.stream().anyMatch(f -> !f.passed() && f.explanation().equals("essentialsdx.command.tpa")));
        assertTrue(PermissionInspector.conditionalHint("tpaauto").contains("disconnect"));
    }
    @Test void selfDoesNotRequireOthersButTargetingOthersDoes() {
        var access = new CommandRegistry.CommandAccess("heal", "essentialsdx.command.heal", Module.UTILITY, true, true);
        Set<String> nodes = Set.of("essentialsdx.command.heal.others");
        var self = PermissionInspector.inspect(access, access.permission()::equals, nodes, false, true);
        assertTrue(self.stream().allMatch(PermissionInspector.Finding::passed));
        var others = PermissionInspector.inspect(access, access.permission()::equals, nodes, true, true);
        assertTrue(others.stream().anyMatch(f -> !f.passed() && f.explanation().endsWith(".others")));
    }
    @Test void disabledModuleAndFoliaRestrictionCannotBeFixedWithPermissions() {
        var access = new CommandRegistry.CommandAccess("enderchest", "essentialsdx.command.enderchest", Module.UTILITY, false, false);
        var report = PermissionInspector.inspect(access, ignored -> true, Set.of(), true, true);
        assertEquals(3, report.stream().filter(f -> !f.passed()).count());
        assertTrue(report.stream().anyMatch(f -> f.explanation().contains("commands.enderchest")));
    }
}
