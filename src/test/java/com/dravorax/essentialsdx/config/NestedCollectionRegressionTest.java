package com.dravorax.essentialsdx.config;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NestedCollectionRegressionTest {
    @TempDir Path root;
    @Test void removedNestedHelpAndAnnouncementsStayRemovedAfterSaveReloadAndPreset() throws Exception {
        var fixture = new ConfigurationManagerTest(); fixture.root = root;
        try {
            fixture.setup();
            String help = "modules/player/help-menu.yml", announcements = "modules/announcements/content.yml";
            fixture.manager.saveChanges(List.of(new ConfigurationManager.Change(help,"categories.travel.entries.automatic-requests",null),
                    new ConfigurationManager.Change(announcements,"groups.community.announcements.discord",null)));
            assertRemoved(fixture.manager);
            var restart = new ConfigurationManager(fixture.plugin); restart.initialize(); assertRemoved(restart);
            var review = restart.prepareReview(); restart.saveReviewedChanges(restart.visualPresetChanges(review),review); assertRemoved(restart);
        } finally { fixture.closeMaterialFixture(); }
    }
    private void assertRemoved(ConfigurationManager manager) {
        assertFalse(manager.file("modules/player/help-menu.yml").getConfigurationSection("categories.travel.entries").getKeys(false).contains("automatic-requests"));
        assertFalse(manager.file("modules/announcements/content.yml").getConfigurationSection("groups.community.announcements").getKeys(false).contains("discord"));
    }
}
