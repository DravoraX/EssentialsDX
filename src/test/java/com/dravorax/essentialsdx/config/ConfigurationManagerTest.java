package com.dravorax.essentialsdx.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;
import java.util.zip.ZipFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigurationManagerTest {
    @TempDir Path root;
    ConfigurationManager manager;
    @Test void reportLimitsAreValidatedAndLegacyWindowMigratesWithoutRewritingTheDisk() throws Exception {
        String file = "modules/moderation/cases.yml";
        var live = manager.file(file);
        assertEquals(3, live.getInt("report-rate-limit.maximum"));
        assertEquals(60, live.getInt("report-rate-limit.window-seconds"));
        assertThrows(ConfigurationException.class, () -> manager.setAndSave(file, "report-rate-limit.maximum", 101));
        assertThrows(ConfigurationException.class, () -> manager.setAndSave(file, "report-rate-limit.window-seconds", 0));
        assertSame(live, manager.file(file));
        String legacy = "enabled: true\nreport-cooldown-seconds: 45\n";
        Files.writeString(root.resolve(file), legacy);
        manager.applyReviewedReload(manager.prepareReview());
        assertEquals(3, manager.file(file).getInt("report-rate-limit.maximum"));
        assertEquals(45, manager.file(file).getInt("report-rate-limit.window-seconds"));
        assertEquals(legacy, Files.readString(root.resolve(file)));
        Files.writeString(root.resolve(file), legacy + "report-rate-limit: invalid\n");
        assertThrows(ConfigurationException.class, manager::prepareReview);
        assertEquals(45, manager.file(file).getInt("report-rate-limit.window-seconds"));
    }
    @Test void inventoryModuleSettingsRejectUnsafeEditsBeforePublication() {
        String trade = "modules/trade/config.yml", restore = "modules/inventoryrestore/config.yml";
        long revision = manager.revision();
        assertThrows(ConfigurationException.class, () -> manager.setAndSave(trade,"confirmation-seconds",0));
        assertThrows(ConfigurationException.class, () -> manager.setAndSave(trade,"blocked-items",java.util.List.of("unknown-material")));
        assertThrows(ConfigurationException.class, () -> manager.setAndSave(restore,"max-per-player",1));
        assertThrows(ConfigurationException.class, () -> manager.setAndSave(restore,"retention-days",0));
        assertEquals(revision,manager.revision());
        assertEquals(4,manager.file(trade).getInt("confirmation-seconds"));
        assertEquals(60,manager.file(restore).getInt("max-per-player"));
    }

    @Test void timeModuleRejectsMalformedPresetsWithoutReplacingTheWorkingSnapshot() {
        var live=manager.file("modules/time/config.yml");
        for(Object value:java.util.List.of(-1,24000,1.5,"noon")) {
            assertThrows(ConfigurationException.class,()->manager.setAndSave("modules/time/config.yml","presets.day",value));
            assertSame(live,manager.file("modules/time/config.yml"));
        }
        for(Object value:java.util.List.of("world",java.util.List.of(1),java.util.List.of("")))
            assertThrows(ConfigurationException.class,()->manager.setAndSave("modules/time/config.yml","allowed-worlds",value));
        manager.setAndSave("modules/time/config.yml","presets.day",6000);
        assertEquals(6000,manager.file("modules/time/config.yml").getInt("presets.day"));
    }
    @Test void independentGuiReloadReviewSurvivesAnotherPreviewButRejectsDiskChanges() throws Exception {
        var reviewed=manager.prepareReview();manager.prepareReload();assertDoesNotThrow(()->manager.applyReviewedReload(reviewed));
        var stale=manager.prepareReview();
        String file = "modules/warps/config.yml";
        var live = manager.file(file);
        var path = root.resolve(file);
        String externallyEdited = Files.readString(path).replace("enabled: true", "enabled: false");
        Files.writeString(path, externallyEdited);
        var reload = assertThrows(ConfigurationException.class, () -> manager.applyReviewedReload(stale));
        assertEquals(java.util.List.of("Files changed since the reload review: " + file
                + ". Click Check Again to review the current files."), reload.problems());
        var setup = assertThrows(ConfigurationException.class, () -> manager.saveReviewedChanges(java.util.List.of(), stale));
        assertEquals(java.util.List.of("Files changed since the setup review: " + file
                + ". Reopen the setup wizard."), setup.problems());
        assertSame(live, manager.file(file));
        assertEquals(stale.revision(), manager.revision());
        assertEquals(externallyEdited, Files.readString(path));
        manager.applyReviewedReload(manager.prepareReview());
        assertFalse(manager.file(file).getBoolean("enabled"));
    }
    @Test void staleRuntimeReviewPointsBackToTheCorrectScreen() {
        var stale = manager.prepareReview();
        manager.applyReviewedReload(manager.prepareReview());
        long revision = manager.revision();
        var reload = assertThrows(ConfigurationException.class, () -> manager.applyReviewedReload(stale));
        assertEquals(java.util.List.of("Runtime configuration changed since the reload review. "
                + "Click Check Again to review the current files."), reload.problems());
        var setup = assertThrows(ConfigurationException.class, () -> manager.saveReviewedChanges(java.util.List.of(), stale));
        assertEquals(java.util.List.of("Runtime configuration changed since the setup review. "
                + "Reopen the setup wizard."), setup.problems());
        assertEquals(revision, manager.revision());
    }
    @Test void setupModuleEnablementPublishesAllLiveSwitchesAndPreservesCommandRestrictions() {
        manager.setAndSave("modules/discord/config.yml","webhook-url","https://discord.com/api/webhooks/123456789012345678/abcdefghijklmnopqrstuvwxyz0123456789");
        var changes=new java.util.ArrayList<ConfigurationManager.Change>();
        for(var module:com.dravorax.essentialsdx.module.ModuleManager.Module.values())changes.add(new ConfigurationManager.Change(module.configurationFile(),"enabled",false));
        manager.saveChanges(changes);manager.setAndSave("modules/warps/config.yml","commands.warp",false);
        var baseline=manager.prepareReview();changes.replaceAll(change->new ConfigurationManager.Change(change.file(),change.path(),true));
        manager.saveReviewedSetup(changes,baseline,mock(com.dravorax.essentialsdx.storage.LocationRepository.class),null,null,null,null);
        var modules=new com.dravorax.essentialsdx.module.ModuleManager(manager);modules.reload();
        assertTrue(modules.states().entrySet().stream().filter(entry -> entry.getKey()!=com.dravorax.essentialsdx.module.ModuleManager.Module.MULTIREGION).allMatch(entry -> entry.getValue()));
        assertFalse(modules.enabled(com.dravorax.essentialsdx.module.ModuleManager.Module.MULTIREGION), "Regional worker startup cannot activate through a live GUI toggle");
        assertTrue(manager.restartRequired().stream().anyMatch(key -> key.startsWith("modules/multiregion/config.yml:")));
        assertFalse(modules.commandEnabled(com.dravorax.essentialsdx.module.ModuleManager.Module.WARPS,"warp"));
    }
    @Test void visualPresetIsDraftOnlyAndAppliesWithoutResettingServerAuthorityOrGameplay() throws Exception {
        manager.setAndSave("appearance.yml", "palette.lime", "#123456");
        manager.setAndSave("modules/rtp/worlds.yml", "destinations.nether.world", "private_nether");
        manager.setAndSave("modules/kits/menu.yml", "hide-locked", true);
        manager.setAndSave("modules/player/help-menu.yml", "categories.travel.enabled", false);
        manager.setAndSave("modules/player/help-menu.yml", "categories.staff", null);
        var reviewed = manager.prepareReview(); var draft = manager.visualPresetChanges(reviewed);
        assertEquals("#123456", manager.file("appearance.yml").getString("palette.lime"), "Draft cannot mutate active settings");
        assertTrue(draft.stream().anyMatch(c -> c.file().equals("appearance.yml") && c.path().equals("palette.lime")));
        assertTrue(draft.stream().noneMatch(c -> c.path().startsWith("categories.staff.")), "Never recreate an owner-removed category without its access settings");
        manager.saveReviewedChanges(draft, reviewed);
        assertEquals("#B9F541", manager.file("appearance.yml").getString("palette.lime"));
        assertEquals("private_nether", manager.file("modules/rtp/worlds.yml").getString("destinations.nether.world"));
        assertTrue(manager.file("modules/kits/menu.yml").getBoolean("hide-locked"));
        assertFalse(manager.file("modules/player/help-menu.yml").getBoolean("categories.travel.enabled"));
        assertFalse(manager.file("modules/player/help-menu.yml").isSet("categories.staff"));
    }

    @Test void invalidKitClickModesKeepLastGoodConfigAndForeignThemeReviewsAreRefused() {
        var live = manager.file("modules/kits/menu.yml");
        assertThrows(ConfigurationException.class, () -> manager.setAndSave("modules/kits/menu.yml", "primary-action", "GRANT_NOW"));
        assertSame(live, manager.file("modules/kits/menu.yml"));
        assertThrows(IllegalArgumentException.class, () -> manager.visualPresetChanges(null));
    }
    @Test void fixedSellChestLoadsWithoutASizeAndToleratesOldLayoutSettings() {
        final String file = "modules/economy/sell-menu.yml";
        assertFalse(manager.file(file).isSet("size"));
        assertDoesNotThrow(() -> manager.setAndSave(file, "size", 27));
        assertDoesNotThrow(() -> manager.setAndSave(file, "confirm-slot", 48));
        assertThrows(ConfigurationException.class, () -> manager.setAndSave(file, "title", ""));
    }

    @Test void caseMenuRejectsInvalidSettingsWithoutReplacingWorkingConfiguration() {
        String file = "modules/moderation/case-menu.yml"; var live = manager.file(file);
        for (String key : java.util.List.of("enabled", "actions.assign", "actions.note", "actions.evidence", "actions.appeal", "actions.close", "actions.reopen")) {
            assertThrows(ConfigurationException.class, () -> manager.setAndSave(file, key, "yes"));
            assertSame(live, manager.file(file));
        }
        for (Object size : java.util.List.of(27, 35, 55, 54.5, "huge")) {
            assertThrows(ConfigurationException.class, () -> manager.setAndSave(file, "size", size));
            assertSame(live, manager.file(file));
        }
        for (String key : java.util.List.of("detail-title", "audit-title", "text-title", "review-title", "loading-title")) {
            assertThrows(ConfigurationException.class, () -> manager.setAndSave(file, key, 123));
            assertSame(live, manager.file(file));
        }
        assertThrows(ConfigurationException.class, () -> manager.setAndSave(file, "case-open-material", "NOT_A_MATERIAL"));
        assertSame(live, manager.file(file));
    }
    @Test void speedSettingsRejectWrongTypesAndOutOfRangeValuesWithoutReplacingLiveSnapshot() {
        String file = "modules/utility/speeds.yml";
        var live = manager.file(file);
        for (String key : java.util.List.of("enabled", "persistence-enabled", "restore-on-join", "restore-requires-permission")) {
            assertThrows(ConfigurationException.class, () -> manager.setAndSave(file, key, "yes"));
            assertSame(live, manager.file(file));
        }
        for (String key : java.util.List.of("maximum-walk-level", "maximum-fly-level")) {
            for (Object value : java.util.List.of(0, 11, 1.5, "fast")) {
                assertThrows(ConfigurationException.class, () -> manager.setAndSave(file, key, value));
                assertSame(live, manager.file(file));
            }
        }
    }
    JavaPlugin plugin;
    org.mockito.MockedStatic<org.bukkit.Material> materials;
    @org.junit.jupiter.api.AfterEach void closeMaterialFixture() { if (materials != null) materials.close(); }
    @BeforeEach void setup() throws Exception {
        // Spigot's item/block predicates require running registries. Preserve real
        // material lookup and use the API's declared ItemType constants for this
        // offline fixture. Looking up a field (without reading it) does not initialize
        // ItemType or Registry. Real-server smoke tests exercise the actual registries.
        materials = mockStatic(org.bukkit.Material.class, withSettings().defaultAnswer(CALLS_REAL_METHODS).stubOnly());
        final var materialIcons = new java.util.EnumMap<org.bukkit.Material, org.bukkit.Material>(org.bukkit.Material.class);
        materials.when(() -> org.bukkit.Material.matchMaterial(anyString())).thenAnswer(call -> {
            org.bukkit.Material actual = (org.bukkit.Material) call.callRealMethod();
            if (actual == null) return null;
            if (materialIcons.containsKey(actual)) return materialIcons.get(actual);
            final boolean air = actual == org.bukkit.Material.AIR
                    || actual == org.bukkit.Material.CAVE_AIR || actual == org.bukkit.Material.VOID_AIR;
            final boolean item = declaredItem(actual);
            org.bukkit.Material icon = mock(org.bukkit.Material.class, withSettings().stubOnly());
            when(icon.isItem()).thenReturn(item);
            when(icon.isAir()).thenReturn(air);
            when(icon.getMaxStackSize()).thenReturn(64); // Registry-free fixture; native kit tests verify actual item caps.
            materialIcons.put(actual, icon);
            return icon;
        });
        plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(root.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(plugin.getResource(anyString())).thenAnswer(call ->
                getClass().getClassLoader().getResourceAsStream(call.getArgument(0)));
        doAnswer(call -> {
            String name = call.getArgument(0);
            Path destination = root.resolve(name);
            Files.createDirectories(destination.getParent());
            try (var input = getClass().getClassLoader().getResourceAsStream(name)) {
                Files.copy(input, destination);
            }
            return null;
        }).when(plugin).saveResource(anyString(), anyBoolean());
        manager = new ConfigurationManager(plugin);
        manager.initialize();
    }

    private static boolean declaredItem(final org.bukkit.Material material) {
        try {
            org.bukkit.inventory.ItemType.class.getField(material.name());
            return true;
        } catch (final NoSuchFieldException notAnItem) {
            return false;
        }
    }
    @Test void collidingStoragePathsRejectWholeChangeBeforeWritingAnything() throws Exception {
        String disk = Files.readString(root.resolve("storage.yml"));
        var live = manager.file("storage.yml");
        for (String invalid : java.util.List.of("APPEARANCE.yml", "data/profiles.yml", "data/moderation.yml.sqlite", "recovery/file-transactions.sqlite")) {
            var failure = assertThrows(ConfigurationException.class, () -> manager.setAndSave("storage.yml", "storage.file", invalid));
            assertTrue(failure.getMessage().contains("storage.file"));
            assertSame(live, manager.file("storage.yml"));
            assertEquals(disk, Files.readString(root.resolve("storage.yml")));
        }
    }
    @Test void setupSettingsAndBothSpawnsCommitTogetherAndReload() throws Exception {
        var locations = new com.dravorax.essentialsdx.storage.LocationRepository(plugin,
                mock(com.dravorax.essentialsdx.platform.PlatformScheduler.class), "data/locations.yml");
        locations.load();
        var spawn = new com.dravorax.essentialsdx.api.model.StoredLocation("world", 20, 80, 0, 0, 0, null, null);
        var first = new com.dravorax.essentialsdx.api.model.StoredLocation("world", 40, 80, 0, 0, 0, null, null);
        manager.saveReviewedSetup(java.util.List.of(new ConfigurationManager.Change("appearance.yml", "typography.small-caps", false)),
                manager.prepareReview(), locations, spawn, first, null, null);
        assertFalse(manager.file("appearance.yml").getBoolean("typography.small-caps"));
        assertEquals(spawn, locations.spawn().orElseThrow()); assertEquals(first, locations.firstSpawn().orElseThrow());
        var restarted = new ConfigurationManager(plugin); restarted.initialize();
        var stored = new com.dravorax.essentialsdx.storage.LocationRepository(plugin,
                mock(com.dravorax.essentialsdx.platform.PlatformScheduler.class), "data/locations.yml"); stored.load();
        assertFalse(restarted.file("appearance.yml").getBoolean("typography.small-caps"));
        assertEquals(spawn, stored.spawn().orElseThrow()); assertEquals(first, stored.firstSpawn().orElseThrow());
    }
    @Test void staleSpawnPreventsAnyWizardConfigurationCommit() {
        var locations = new com.dravorax.essentialsdx.storage.LocationRepository(plugin,
                mock(com.dravorax.essentialsdx.platform.PlatformScheduler.class), "data/locations.yml"); locations.load();
        var spawn = new com.dravorax.essentialsdx.api.model.StoredLocation("world", 20, 80, 0, 0, 0, null, null);
        var baseline = manager.prepareReview(); locations.spawn(spawn);
        assertThrows(IllegalStateException.class, () -> manager.saveReviewedSetup(java.util.List.of(
                new ConfigurationManager.Change("appearance.yml", "typography.small-caps", false)), baseline,
                locations, spawn, null, null, null));
        assertTrue(manager.file("appearance.yml").getBoolean("typography.small-caps"));
        assertEquals(baseline.revision(), manager.revision());
    }
    @Test void invalidWizardConfigurationCannotChangeSpawn() {
        var locations = new com.dravorax.essentialsdx.storage.LocationRepository(plugin,
                mock(com.dravorax.essentialsdx.platform.PlatformScheduler.class), "data/locations.yml"); locations.load();
        var spawn = new com.dravorax.essentialsdx.api.model.StoredLocation("world", 20, 80, 0, 0, 0, null, null);
        assertThrows(ConfigurationException.class, () -> manager.saveReviewedSetup(java.util.List.of(
                new ConfigurationManager.Change("appearance.yml", "palette.red", "invalid")), manager.prepareReview(),
                locations, spawn, null, null, null));
        assertTrue(locations.spawn().isEmpty()); assertFalse(Files.exists(root.resolve("data/locations.yml")));
    }
    @Test void setupRefusesPendingLocationPathChangeUntilRestart() throws Exception {
        var path = root.resolve("storage.yml"); Files.writeString(path, Files.readString(path).replace("data/locations.yml", "data/other.yml"));
        var locations = new com.dravorax.essentialsdx.storage.LocationRepository(plugin,
                mock(com.dravorax.essentialsdx.platform.PlatformScheduler.class), "data/locations.yml"); locations.load();
        var spawn = new com.dravorax.essentialsdx.api.model.StoredLocation("world", 20, 80, 0, 0, 0, null, null);
        assertThrows(ConfigurationException.class, () -> manager.saveReviewedSetup(java.util.List.of(), manager.prepareReview(),
                locations, spawn, null, null, null));
        assertTrue(locations.spawn().isEmpty());
    }
    @Test void startupRefusesBrokenRecoveryBeforeReadingConfigurations() throws Exception {
        try (var db = java.sql.DriverManager.getConnection("jdbc:sqlite:" + root.resolve(com.dravorax.essentialsdx.storage.FileTransactionJournal.JOURNAL));
             var sql = db.createStatement()) {
            sql.executeUpdate("INSERT INTO edx_file_transaction(slot,id,state) VALUES(1,'test','PREPARED')");
        }
        var restarted = new ConfigurationManager(plugin);
        assertThrows(IllegalStateException.class, restarted::initialize);
        assertEquals(0, restarted.revision());
    }
    @Test void invalidRtpBudgetAndCountdownOverridesNeverReplaceWorkingConfig() {
        for (var change : java.util.List.of(
                new ConfigurationManager.Change("modules/rtp/config.yml", "search.maximum-concurrent", 0),
                new ConfigurationManager.Change("modules/rtp/config.yml", "search.timeout-seconds", 999),
                new ConfigurationManager.Change("modules/homes/config.yml", "teleport.delay-seconds", -2),
                new ConfigurationManager.Change("modules/teleport/config.yml", "countdown.display", "SUBTITLE_ONLY"),
                new ConfigurationManager.Change("modules/rtp/config.yml", "teleport.countdown-display", "SOMETHING"))) {
            long revision = manager.revision();
            var failure = assertThrows(ConfigurationException.class, () -> manager.saveChanges(java.util.List.of(change)));
            assertTrue(failure.getMessage().contains(change.file())); assertEquals(revision, manager.revision());
        }
    }

    @Test void adminModuleSwitchNamesUnappliedFilesAndPreservesBothDiskAndRuntime() throws Exception {
        long revision = manager.revision(); Path path = root.resolve("modules/rtp/config.yml");
        String edited = Files.readString(path).replace("maximum-attempts: 24", "maximum-attempts: 25");
        Files.writeString(path, edited);
        var failure = assertThrows(ConfigurationException.class, () -> manager.saveReviewedChanges(
                java.util.List.of(new ConfigurationManager.Change("modules/countdown/config.yml", "enabled", false)), revision));
        assertTrue(failure.getMessage().contains("modules/rtp/config.yml"));
        assertEquals(edited, Files.readString(path)); assertEquals(revision, manager.revision());
        assertTrue(manager.file("modules/countdown/config.yml").getBoolean("enabled"));
    }
    @Test void newPresentationConfigIsValidatedBeforeAnythingIsPublished() {
        for (var change : java.util.List.of(
                new ConfigurationManager.Change("modules/countdown/config.yml", "default-seconds", 9999),
                new ConfigurationManager.Change("modules/countdown/config.yml", "audience", "EVERYTHING"),
                new ConfigurationManager.Change("modules/countdown/config.yml", "volume", Double.NaN),
                new ConfigurationManager.Change("modules/economy/baltop-menu.yml", "size", 28),
                new ConfigurationManager.Change("modules/announcements/content.yml", "groups.community.interval-seconds", 1),
                new ConfigurationManager.Change("modules/announcements/content.yml", "groups.community.enabled", "yesplease"),
                new ConfigurationManager.Change("modules/announcements/broadcast.yml", "stay", -1))) {
            long before = manager.revision();
            var failure = assertThrows(ConfigurationException.class, () -> manager.saveChanges(java.util.List.of(change)));
            assertTrue(failure.getMessage().contains(change.file()), failure.getMessage());
            assertEquals(before, manager.revision());
        }
    }
    @Test void announcementIntervalReloadNoLongerRequiresRestart() {
        manager.setAndSave("modules/announcements/config.yml", "interval-seconds", 600);
        assertFalse(manager.restartRequired().contains("modules/announcements/config.yml:interval-seconds"));
    }
    @Test void publishedKitSnapshotNeverWaitsForConfigurationWriterMonitor() throws Exception {
        var expected = manager.file("modules/kits/definitions.yml");
        long revision = manager.revision();
        try (var worker = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            synchronized (manager) {
                // This monitor is held during parse/backup/save; region reads must not wait.
                var read = worker.submit(() -> manager.fileSnapshot("modules/kits/definitions.yml"));
                var snapshot = read.get(2, java.util.concurrent.TimeUnit.SECONDS);
                assertEquals(revision, snapshot.revision()); assertSame(expected, snapshot.file());
            }
        }
        manager.setAndSave("modules/kits/definitions.yml", "kits.starter.cooldown-seconds", 42);
        var next = manager.fileSnapshot("modules/kits/definitions.yml");
        assertEquals(manager.revision(), next.revision()); assertNotEquals(revision, next.revision());
        assertEquals(42, next.file().getInt("kits.starter.cooldown-seconds"));
        assertNotSame(expected, next.file());
    }
    @Test void setupReviewsPreexistingDiskEditsAndPersistsWizardChanges() throws Exception {
        var path = root.resolve("modules/rtp/worlds.yml");
        Files.writeString(path, Files.readString(path).replace("world: world_nether", "world: survival_nether"));
        var baseline = manager.prepareReview();
        assertEquals("survival_nether", baseline.file("modules/rtp/worlds.yml").getString("destinations.nether.world"));
        assertTrue(baseline.changes().contains("modules/rtp/worlds.yml:destinations.nether.world"));
        assertEquals("world_nether", manager.file("modules/rtp/worlds.yml").getString("destinations.nether.world"));
        manager.saveReviewedChanges(java.util.List.of(new ConfigurationManager.Change(
                "modules/rtp/worlds.yml", "destinations.overworld.world", "survival")), baseline);
        manager.reload();
        assertEquals("survival", manager.file("modules/rtp/worlds.yml").getString("destinations.overworld.world"));
        assertEquals("survival_nether", manager.file("modules/rtp/worlds.yml").getString("destinations.nether.world"));
    }
    @Test void setupRejectsPostReviewDiskEditsWithoutPublishingAnything() throws Exception {
        var baseline = manager.prepareReview();
        var previous = manager.file("appearance.yml");
        var path = root.resolve("modules/rtp/worlds.yml");
        Files.writeString(path, Files.readString(path) + "\n# newer edit\n");
        var failure = assertThrows(ConfigurationException.class, () -> manager.saveReviewedChanges(
                java.util.List.of(new ConfigurationManager.Change("appearance.yml", "typography.small-caps", false)), baseline));
        assertTrue(failure.getMessage().contains("modules/rtp/worlds.yml"));
        assertSame(previous, manager.file("appearance.yml"));
        assertTrue(Files.readString(path).contains("# newer edit"));
    }
    @Test void setupBaselineIsSingleUseAndRejectsPublishedRevisionChanges() {
        var baseline = manager.prepareReview();
        manager.saveReviewedChanges(java.util.List.of(), baseline);
        assertThrows(ConfigurationException.class, () -> manager.saveReviewedChanges(java.util.List.of(), baseline));
        var second = manager.prepareReview();
        manager.reload();
        assertThrows(ConfigurationException.class, () -> manager.saveReviewedChanges(java.util.List.of(), second));
    }
    @Test void setupCannotOpenMalformedDiskAndDoesNotLeakSecrets() throws Exception {
        var previous = manager.file("storage.yml");
        Files.writeString(root.resolve("storage.yml"), "password: [private-setup-secret\n");
        var failure = assertThrows(ConfigurationException.class, manager::prepareReview);
        assertTrue(failure.getMessage().contains("storage.yml"));
        assertFalse(failure.getMessage().contains("private-setup-secret"));
        assertSame(previous, manager.file("storage.yml"));
    }
    @Test void setupPreservesRestartOnlyPolicy() throws Exception {
        var path = root.resolve("storage.yml");
        String old = manager.file("storage.yml").getString("storage.file");
        Files.writeString(path, Files.readString(path).replace(old, "data/reviewed-locations.yml"));
        var baseline = manager.prepareReview();
        assertTrue(baseline.restartRequired().contains("storage.yml:storage.file"));
        manager.saveReviewedChanges(java.util.List.of(), baseline);
        assertEquals(old, manager.file("storage.yml").getString("storage.file"));
        assertTrue(manager.restartRequired().contains("storage.yml:storage.file"));
    }
    @Test void olderHomeMaterialMigratesWithoutOverridingExplicitNewChoice() throws Exception {
        var path = root.resolve("modules/homes/menu.yml");
        Files.writeString(path, "home-material: BLUE_BED\n");
        manager.reload();
        assertEquals("BLUE_BED", manager.file("modules/homes/menu.yml").getString("entry-material"));
        Files.writeString(path, "home-material: BLUE_BED\nentry-material: WHITE_BED\n");
        manager.reload();
        assertEquals("WHITE_BED", manager.file("modules/homes/menu.yml").getString("entry-material"));
    }
    @Test void malformedYamlKeepsEntirePreviousSnapshot() throws Exception {
        var previous = manager.file("appearance.yml");
        Files.writeString(root.resolve("modules/rtp/worlds.yml"), "destinations: [broken");
        var failure = assertThrows(ConfigurationException.class, manager::reload);
        assertTrue(failure.getMessage().contains("modules/rtp/worlds.yml"));
        assertSame(previous, manager.file("appearance.yml"));
    }
    @Test void kitEditorDoesNotResurrectDeletedBundledSlotsOrTiers() {
        manager.saveChanges(java.util.List.of(
                new ConfigurationManager.Change("modules/kits/definitions.yml", "kits.starter.tiers.1.items", java.util.Map.of("4", "material:STONE:2")),
                new ConfigurationManager.Change("modules/kits/definitions.yml", "kits.starter.tiers.2", null)));
        manager.reload();
        var definition = manager.file("modules/kits/definitions.yml");
        assertEquals(java.util.Set.of("4"), definition.getConfigurationSection("kits.starter.tiers.1.items").getKeys(false));
        assertEquals(java.util.Set.of("1"), definition.getConfigurationSection("kits.starter.tiers").getKeys(false));
    }
    @Test void badKitStructureOrWebhookKeepsPreviousWorkingFiles() {
        var old = manager.file("modules/kits/definitions.yml");
        assertThrows(ConfigurationException.class, () -> manager.setAndSave("modules/kits/definitions.yml", "kits.starter.claim-money", "1e100000000"));
        assertSame(old, manager.file("modules/kits/definitions.yml"));
        assertThrows(ConfigurationException.class, () -> manager.setAndSave("modules/discord/config.yml", "webhook-url", "https://127.0.0.1/private-secret"));
        assertSame(old, manager.file("modules/kits/definitions.yml"));
    }
    @Test void invalidVisualValuesKeepWorkingSnapshotAndNameTheirFile() {
        var old = manager.file("modules/moderation/punish-menu.yml");
        for (String invalid : java.util.List.of("AIR", "CAVE_AIR", "VOID_AIR", "WATER", "LAVA", "NOT_A_MATERIAL")) {
            var failure = assertThrows(ConfigurationException.class, () -> manager.setAndSave(
                    "modules/moderation/punish-menu.yml", "confirm-material", invalid));
            assertTrue(failure.getMessage().contains("modules/moderation/punish-menu.yml"));
            assertSame(old, manager.file("modules/moderation/punish-menu.yml"));
        }
        assertThrows(ConfigurationException.class, () -> manager.setAndSave(
                "modules/player/help-menu.yml", "header-lore", java.util.List.of(42)));
    }
    @Test void hostilePriceExponentIsRejectedAndEmptyPrefixRemainsSupported() {
        assertThrows(ConfigurationException.class, () -> manager.setAndSave(
                "modules/economy/sell-prices.yml", "prices.STONE", "1e100000000"));
        manager.setAndSave("messages.yml", "prefix", "");
        assertEquals("", manager.file("messages.yml").getString("prefix"));
    }
    @Test void worthPricesPublishAsAnImmutableSnapshotAndMalformedEditsAreRejected() {
        final String path = "modules/worth/config.yml";
        final var before = manager.sellPricing();
        assertThrows(ConfigurationException.class, () -> manager.setAndSave(path, "prices.DIRT", "1e100000000"));
        assertThrows(ConfigurationException.class, () -> manager.setAndSave(path, "lore", "No worth amount"));
        assertSame(before, manager.sellPricing());

        manager.setAndSave(path, "prices.DIRT", "30.00");
        final var active = manager.sellPricing();
        assertEquals(java.math.BigDecimal.ZERO, before.stackValue("DIRT", 2));
        assertEquals(new java.math.BigDecimal("60.00"), active.stackValue("DIRT", 2));
        assertThrows(UnsupportedOperationException.class, () -> active.unitPrices().clear());
    }
    @Test void malformedSecretDoesNotAppearInValidationErrors() throws Exception {
        Files.writeString(root.resolve("storage.yml"), "password: [private-secret-do-not-log\n");
        var failure = assertThrows(ConfigurationException.class, manager::reload);
        assertTrue(failure.getMessage().contains("storage.yml"));
        assertTrue(failure.getMessage().contains("line"));
        assertFalse(failure.getMessage().contains("private-secret-do-not-log"));
    }
    @Test void legacyChainMenuMaterialMigratesToCurrentItemName() {
        manager.setAndSave("modules/player/help-menu.yml", "categories.moderation.entries.control.material", "CHAIN");
        assertEquals("IRON_CHAIN", manager.file("modules/player/help-menu.yml")
                .getString("categories.moderation.entries.control.material"));
    }
    @Test void olderFilesReceiveNestedDefaultsEvenWithExplicitGetterFallbacks() throws Exception {
        Files.writeString(root.resolve("storage.yml"), "storage:\n  type: YAML\n  file: data/locations.yml\n");
        assertDoesNotThrow(manager::reload);
        assertEquals("localhost", manager.file("storage.yml").getString("economy.postgresql.host", ""));
        assertEquals("essentialsdx", manager.file("storage.yml").getString("economy.postgresql.database", ""));
    }
    @Test void invalidBalancePolicyKeepsPreviousConfiguration() {
        assertThrows(ConfigurationException.class, () -> manager.setAndSave("modules/economy/config.yml", "starting-balance", -1));
        assertThrows(ConfigurationException.class, () -> manager.setAndSave("modules/economy/config.yml", "maximum-balance", 0));
    }
    @Test void explicitlyEmptyPricesAreNotRepopulatedOnUpgrade() throws Exception {
        Files.writeString(root.resolve("modules/economy/sell-prices.yml"), "enabled: true\nprices: {}\n");
        manager.reload();
        assertTrue(manager.file("modules/economy/sell-prices.yml").getConfigurationSection("prices").getKeys(false).isEmpty());
    }
    @Test void profileCheckpointBoundsPreserveWorkingConfigAndValidChangeRequiresRestart() throws Exception {
        String original = Files.readString(root.resolve("storage.yml"));
        var active = manager.file("storage.yml");
        for (Object invalid : java.util.List.of(0, 9, 301, "often")) {
            assertThrows(ConfigurationException.class,
                    () -> manager.setAndSave("storage.yml", "profiles.checkpoint-seconds", invalid));
            assertSame(active, manager.file("storage.yml"));
            assertEquals(original, Files.readString(root.resolve("storage.yml")));
        }
        manager.setAndSave("storage.yml", "profiles.checkpoint-seconds", 120);
        assertEquals(60, manager.file("storage.yml").getInt("profiles.checkpoint-seconds"));
        assertTrue(manager.restartRequired().contains("storage.yml:profiles.checkpoint-seconds"));
    }

    @Test void invalidRecoveryLimitsPreserveWorkingFileAndSnapshot() throws Exception {
        String file = "modules/homes/config.yml";
        var old = manager.file(file);
        String disk = Files.readString(root.resolve(file));
        for (var entry : java.util.Map.<String, Object>of(
                "safe-recovery.enabled", "perhaps",
                "safe-recovery.horizontal-radius", 5,
                "safe-recovery.vertical-radius", -1,
                "safe-recovery.maximum-checks", 129).entrySet()) {
            var failure = assertThrows(ConfigurationException.class, () -> manager.setAndSave(file, entry.getKey(), entry.getValue()));
            assertTrue(failure.getMessage().contains(file));
            assertSame(old, manager.file(file));
            assertEquals(disk, Files.readString(root.resolve(file)));
        }
    }

    @Test void invalidMovementAndCombatPolicyPreservesDiskAndRuntime() throws Exception {
        String file = "modules/teleport/config.yml";
        var old = manager.file(file);
        String disk = Files.readString(root.resolve(file));
        for (var entry : java.util.Map.<String, Object>of(
                "movement-cancellation.horizontal-epsilon-blocks", Double.NaN,
                "movement-cancellation.vertical-epsilon-blocks", 2.1,
                "combat.enabled", "perhaps",
                "combat.tag-seconds", 0,
                "combat.blocked-reasons", java.util.List.of("home", 42)).entrySet()) {
            var failure = assertThrows(ConfigurationException.class, () -> manager.setAndSave(file, entry.getKey(), entry.getValue()));
            assertTrue(failure.getMessage().contains(file));
            assertSame(old, manager.file(file));
            assertEquals(disk, Files.readString(root.resolve(file)));
        }
    }

    @Test void explicitlyEmptyCombatReasonListStaysEmptyAfterReload() {
        manager.setAndSave("modules/teleport/config.yml", "combat.blocked-reasons", java.util.List.of());
        manager.reload();
        assertTrue(manager.file("modules/teleport/config.yml").getStringList("combat.blocked-reasons").isEmpty());
    }

    @Test void equalRtpRadiiAreRejectedWithoutChangingTheWorkingSnapshot() {
        var old = manager.file("modules/rtp/config.yml");
        assertThrows(ConfigurationException.class, () -> manager.setAndSave("modules/rtp/config.yml", "maximum-radius", 500));
        assertSame(old, manager.file("modules/rtp/config.yml"));
        assertThrows(ConfigurationException.class, () -> manager.setAndSave("modules/rtp/worlds.yml",
                "destinations.overworld.maximum-radius", 500));
    }
    @Test void invalidSemanticValuesAreNotApplied() throws Exception {
        var old = manager.file("modules/utility/config.yml");
        assertThrows(ConfigurationException.class, () ->
                manager.setAndSave("modules/utility/config.yml", "restart.countdown-seconds", -1));
        assertSame(old, manager.file("modules/utility/config.yml"));
        assertFalse(Files.readString(root.resolve("modules/utility/config.yml")).contains("countdown-seconds: -1"));
    }

    @Test void invalidRestartModeOrTitleTimingKeepsWorkingConfiguration() throws Exception {
        String file = "modules/utility/config.yml";
        var old = manager.file(file); String disk = Files.readString(root.resolve(file));
        for (var entry : java.util.Map.<String, Object>of("restart.mode", "SHELL", "restart.title.stay-ticks", 1,
                "restart.title.fade-out-ticks", 100, "restart.external-restart-confirmed", "maybe").entrySet()) {
            var error = assertThrows(ConfigurationException.class, () -> manager.setAndSave(file, entry.getKey(), entry.getValue()));
            assertTrue(error.getMessage().contains(file)); assertSame(old, manager.file(file));
            assertEquals(disk, Files.readString(root.resolve(file)));
        }
    }
    @Test void changesAfterPreviewCannotBeSmuggledIntoConfirm() throws Exception {
        var preview = manager.prepareReload();
        Files.writeString(root.resolve("appearance.yml"), Files.readString(root.resolve("appearance.yml")) + "\n# owner edit\n");
        assertThrows(ConfigurationException.class, () -> manager.applyReload(preview.revision()));
    }
    @Test void oneOwnersPreviewCannotConfirmAnotherOwnersCandidate() {
        var first = manager.prepareReload(); var second = manager.prepareReload();
        assertThrows(ConfigurationException.class, () -> manager.applyReload(first.revision()));
        assertDoesNotThrow(() -> manager.applyReload(second.revision()));
    }
    @Test void automaticBackupContainsRecoverableLastGoodConfig() throws Exception {
        String before = Files.readString(root.resolve("appearance.yml"));
        manager.setAndSave("appearance.yml", "typography.small-caps", false);
        assertFalse(manager.file("appearance.yml").getBoolean("typography.small-caps"));
        try (var paths = Files.list(root.resolve("backups/configuration"))) {
            var archive = paths.findFirst().orElseThrow();
            try (var zip = new ZipFile(archive.toFile())) {
                assertEquals(before, new String(zip.getInputStream(zip.getEntry("appearance.yml")).readAllBytes(),
                        java.nio.charset.StandardCharsets.UTF_8));
            }
        }
    }
    @Test void startupOnlySettingsStayActiveUntilRestart() {
        var old = manager.file("storage.yml").getString("storage.file");
        manager.setAndSave("storage.yml", "storage.file", "data/new-locations.yml");
        assertEquals(old, manager.file("storage.yml").getString("storage.file"));
        assertTrue(manager.restartRequired().contains("storage.yml:storage.file"));
    }
    @Test void allFilesAreValidatedBeforeMultiFileSave() throws Exception {
        String before = Files.readString(root.resolve("appearance.yml"));
        assertThrows(ConfigurationException.class, () -> manager.saveChanges(java.util.List.of(
                new ConfigurationManager.Change("appearance.yml", "typography.small-caps", false),
                new ConfigurationManager.Change("modules/utility/config.yml", "restart.countdown-seconds", -1))));
        assertEquals(before, Files.readString(root.resolve("appearance.yml")));
    }

    @Test void rtpSelectorOverflowRejectsTheEntireCandidateAndNamesBothFiles() throws Exception {
        var previousWorlds = manager.file("modules/rtp/worlds.yml");
        var previousMenu = manager.file("modules/rtp/menu.yml");
        String diskBefore = Files.readString(root.resolve("modules/rtp/worlds.yml"));
        long revisionBefore = manager.revision();
        var failure = assertThrows(ConfigurationException.class, () -> manager.saveChanges(java.util.List.of(
                new ConfigurationManager.Change("modules/rtp/menu.yml", "size", 27),
                new ConfigurationManager.Change("modules/rtp/worlds.yml", "destinations", rtpProfiles(27, 0)))));
        assertTrue(failure.getMessage().contains("modules/rtp/worlds.yml at destinations"));
        assertTrue(failure.getMessage().contains("modules/rtp/menu.yml at size: 27"));
        assertTrue(failure.getMessage().contains("26 destination slots"));
        assertSame(previousWorlds, manager.file("modules/rtp/worlds.yml"));
        assertSame(previousMenu, manager.file("modules/rtp/menu.yml"));
        assertEquals(revisionBefore, manager.revision());
        assertEquals(diskBefore, Files.readString(root.resolve("modules/rtp/worlds.yml")));
    }

    @Test void disabledRtpProfilesDoNotConsumeSelectorCapacity() {
        assertDoesNotThrow(() -> manager.saveChanges(java.util.List.of(
                new ConfigurationManager.Change("modules/rtp/menu.yml", "size", 27),
                new ConfigurationManager.Change("modules/rtp/worlds.yml", "destinations", rtpProfiles(26, 30)))));
        var destinations = manager.file("modules/rtp/worlds.yml").getConfigurationSection("destinations");
        assertEquals(56, destinations.getKeys(false).size());
        assertEquals(26L, destinations.getKeys(false).stream()
                .filter(id -> destinations.getBoolean(id + ".enabled")).count());
        assertEquals(27, manager.file("modules/rtp/menu.yml").getInt("size"));
    }

    @Test void shrinkingRtpSelectorCannotInvalidatePreviouslyAcceptedProfiles() throws Exception {
        manager.setAndSave("modules/rtp/worlds.yml", "destinations", rtpProfiles(27, 0));
        var previousWorlds = manager.file("modules/rtp/worlds.yml");
        var previousMenu = manager.file("modules/rtp/menu.yml");
        String diskBefore = Files.readString(root.resolve("modules/rtp/menu.yml"));
        assertThrows(ConfigurationException.class, () -> manager.setAndSave("modules/rtp/menu.yml", "size", 27));
        assertSame(previousWorlds, manager.file("modules/rtp/worlds.yml"));
        assertSame(previousMenu, manager.file("modules/rtp/menu.yml"));
        assertEquals(diskBefore, Files.readString(root.resolve("modules/rtp/menu.yml")));
    }

    private java.util.Map<String, Object> rtpProfiles(final int enabled, final int disabled) {
        final var template = manager.file("modules/rtp/worlds.yml")
                .getConfigurationSection("destinations.overworld").getValues(false);
        final java.util.Map<String, Object> profiles = new java.util.LinkedHashMap<>();
        for (int index = 0; index < enabled + disabled; index++) {
            final java.util.Map<String, Object> profile = new java.util.LinkedHashMap<>(template);
            profile.put("enabled", index < enabled);
            // Validation must count enabled profiles even if their world is not loaded
            // or a player cannot currently see them. Duplicate requested slots relocate.
            profile.put("world", "unloaded_world_" + index);
            profile.put("permission", "essentialsdx.rtp.fixture." + index);
            profile.put("slot", 20);
            profiles.put("profile_" + index, profile);
        }
        return profiles;
    }
}
