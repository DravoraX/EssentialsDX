package com.dravorax.essentialsdx.config;

import com.dravorax.essentialsdx.economy.SellPricing;
import com.dravorax.essentialsdx.moderation.DurationParser;
import com.dravorax.essentialsdx.storage.FileTransactionJournal;
import com.dravorax.essentialsdx.storage.LocationRepository;
import com.dravorax.essentialsdx.api.model.StoredLocation;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

public final class ConfigurationManager {
    private static final List<String> RESOURCES = List.of(
            "config.yml",
            "messages.yml",
            "appearance.yml",
            "integrations.yml",
            "storage.yml",
            "regions.yml",
            "modules/core/admin-menu.yml",
            "modules/core/setup.yml",
            "modules/core/reload-menu.yml",
            "modules/teleport/config.yml",
            "modules/teleport/tpa-menu.yml",
            "modules/rtp/config.yml",
            "modules/rtp/menu.yml",
            "modules/rtp/worlds.yml",
            "modules/homes/config.yml",
            "modules/homes/menu.yml",
            "modules/warps/config.yml",
            "modules/warps/menu.yml",
            "modules/spawn/config.yml",
            "modules/messaging/config.yml",
            "modules/utility/config.yml",
            "modules/utility/speeds.yml",
            "modules/workstations/config.yml",
            "modules/items/config.yml",
            "modules/kits/config.yml", "modules/kits/definitions.yml", "modules/kits/menu.yml",
            "modules/kits/editor.yml", "modules/kits/messages.yml",
            "modules/kits/rewards.yml",
            "modules/signs/config.yml", "modules/discord/config.yml",
            "modules/economy/config.yml",
            "modules/economy/sell-prices.yml",
            SellPricing.WORTH_FILE,
            "modules/trade/config.yml", "modules/inventoryrestore/config.yml",
            "modules/economy/sell-menu.yml",
            "modules/economy/baltop-menu.yml",
            "modules/moderation/config.yml",
            "modules/moderation/policy.yml",
            "modules/moderation/cases.yml",
            "modules/moderation/case-menu.yml",
            "modules/moderation/punish-menu.yml",
            "modules/moderation/history-menu.yml",
            "modules/staff/config.yml",
            "modules/vanish/config.yml",
            "modules/player/config.yml",
            "modules/player/help-menu.yml",
            "modules/player/player-help-menu.yml",
            "modules/player/rules.yml",
            "modules/stats/config.yml",
            "modules/stats/menu.yml",
            "modules/leaderboards/config.yml",
            "modules/leaderboards/menu.yml",
            "modules/settings/config.yml",
            "modules/settings/menu.yml",
            "modules/nicknames/config.yml",
            "modules/afk/config.yml",
            "modules/joinquit/config.yml",
            "modules/joinquit/welcome-menu.yml",
            "modules/announcements/config.yml",
            "modules/announcements/content.yml",
            "modules/announcements/broadcast.yml",
            "modules/countdown/config.yml",
            "modules/time/config.yml",
            "modules/multiregion/config.yml", "modules/multiregion/menu.yml",
            "modules/hub/config.yml",
            "modules/network/config.yml",
            "modules/antiabuse/config.yml"
            , "modules/maintenance/config.yml", "modules/ipbans/config.yml"
    );
    private static final Map<String, String> LEGACY_LAYOUT = Map.ofEntries(
            Map.entry("modules/teleport/config.yml", "modules/teleport.yml"),
            Map.entry("modules/rtp/config.yml", "modules/rtp.yml"),
            Map.entry("modules/homes/config.yml", "modules/homes.yml"),
            Map.entry("modules/homes/menu.yml", "menus/homes.yml"),
            Map.entry("modules/warps/config.yml", "modules/warps.yml"),
            Map.entry("modules/warps/menu.yml", "menus/warps.yml"),
            Map.entry("modules/spawn/config.yml", "modules/spawn.yml"),
            Map.entry("modules/messaging/config.yml", "modules/messaging.yml"),
            Map.entry("modules/utility/config.yml", "modules/utility.yml"),
            Map.entry("modules/player/rules.yml", "rules.yml")
    );

    private final JavaPlugin plugin;
    private final FileTransactionJournal transactions;
    private volatile Map<String, YamlConfiguration> loaded = Map.of();
    // Readers never acquire the writer's parsing/backup/I/O monitor. Derived prices,
    // config files and revisions publish together so a reader can take one snapshot.
    private record Published(long revision, Map<String, YamlConfiguration> files, SellPricing sellPricing) { }
    private volatile Published published = new Published(0, Map.of(), SellPricing.disabled());
    private volatile List<String> validationWarnings = List.of();
    private volatile List<String> restartRequired = List.of();
    private volatile long revision;
    private List<Change> visualPreset = List.of();
    private long previewSequence;
    private Candidate pending;
    private final java.util.Set<Runnable> reloadListeners = new java.util.concurrent.CopyOnWriteArraySet<>();
    public Runnable onReload(Runnable listener) { reloadListeners.add(listener); return () -> reloadListeners.remove(listener); }
    private Map<String, String> lastGood = Map.of();
    private static final Set<String> RESTART_FILES = Set.of("storage.yml", "integrations.yml", "regions.yml", "modules/multiregion/config.yml");
    private static final Set<String> RESTART_KEYS = Set.of("modules/economy/config.yml:mode",
            "modules/economy/config.yml:decimal-places",
            "modules/economy/config.yml:starting-balance",
            "modules/economy/config.yml:maximum-balance",
            "modules/teleport/config.yml:tpa.request-expiry-seconds",
            "modules/vanish/config.yml:particles.interval-ticks");
    private record Candidate(long revision, long token, Map<String, YamlConfiguration> files,
                             Map<String, String> disk, List<String> changes) { }
    public record Preview(long revision, List<String> changes, List<String> restartRequired) { }
    public record Change(String file, String path, Object value) { }

    /** A private, validated disk baseline for one editor. Values are read-only by convention. */
    public static final class ReviewedState {
        private final ConfigurationManager owner;
        private final long revision;
        private final Map<String, YamlConfiguration> files;
        private final Map<String, String> disk;
        private final List<String> changes;

        private ReviewedState(ConfigurationManager owner, long revision, Map<String, YamlConfiguration> files,
                              Map<String, String> disk, List<String> changes) {
            this.owner = owner;
            this.revision = revision;
            this.files = Map.copyOf(files);
            this.disk = Map.copyOf(disk);
            this.changes = List.copyOf(changes);
        }

        public long revision() { return revision; }
        public List<String> changes() { return changes; }
        public List<String> restartRequired() { return changes.stream().filter(ConfigurationManager::needsRestart).toList(); }
        public YamlConfiguration file(String path) {
            final var result = files.get(path);
            if (result == null) throw new IllegalArgumentException("Unknown configuration file: " + path);
            return result;
        }
    }

    public List<String> restartRequired() { return restartRequired; }
    public long revision() { return published.revision; }
    public SellPricing sellPricing() { return published.sellPricing; }
    public boolean fileRecoveryPaused() { return transactions.recoveryRequired(); }

    public ConfigurationManager(final JavaPlugin plugin) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.transactions = new FileTransactionJournal(plugin.getDataFolder().toPath());
    }

    public void initialize() {
        try {
            final var recovery = transactions.recover();
            if (!recovery.outcome().equals("NONE")) plugin.getLogger().warning("Recovered file transaction "
                    + recovery.id() + ": " + recovery.outcome() + " (" + recovery.files() + " files). Review your setup/configuration.");
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("File recovery stopped startup: " + failure.getMessage(), failure);
        }
        migrateLegacyLayout();
        for (final String resource : RESOURCES) {
            final File target = new File(plugin.getDataFolder(), resource);
            if (!target.isFile()) {
                plugin.saveResource(resource, false);
            }
        }
        reload();
        final Map<String, YamlConfiguration> bundledVisuals = new LinkedHashMap<>();
        for (String resource : RESOURCES) {
            try (InputStream stream = plugin.getResource(resource)) {
                if (stream == null) throw new java.io.IOException("Missing bundled resource " + resource);
                final var defaults = new YamlConfiguration();
                defaults.loadFromString(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
                bundledVisuals.put(resource, defaults);
            } catch (Exception failure) {
                throw new IllegalStateException("Could not prepare visual preset: " + resource, failure);
            }
        }
        visualPreset = VisualPreset.capture(bundledVisuals);
    }

    /** Cached at startup: drafting a theme does no disk I/O on a player region. */
    public List<Change> visualPresetChanges(final ReviewedState reviewed) {
        if (reviewed == null || reviewed.owner != this) throw new IllegalArgumentException("Unknown review");
        return visualPreset.stream().filter(change -> {
            if (omittedCollectionEntry(reviewed.file(change.file()), change.path())) return false;
            if (change.file().equals("modules/rtp/worlds.yml") || change.file().equals("modules/kits/definitions.yml")) {
                String parent = change.path().substring(0, change.path().lastIndexOf('.'));
                if (!reviewed.file(change.file()).isConfigurationSection(parent)) return false;
            }
            return !Objects.equals(reviewed.file(change.file()).get(change.path()), change.value());
        }).toList();
    }

    public synchronized void reload() {
        applyReload(prepareReload().revision());
    }

    /** Performs strict parsing of every managed file, without changing runtime state. */
    public synchronized Preview prepareReload() {
        pending = null;
        final Map<String, String> disk = readDisk();
        final Map<String, YamlConfiguration> next = parse(disk);
        final List<String> changes = changes(next);
        pending = new Candidate(revision, ++previewSequence, next, disk, changes);
        return new Preview(pending.token, changes, changes.stream().filter(ConfigurationManager::needsRestart).toList());
    }

    public synchronized Preview applyReload(final long token) {
        final Candidate candidate = pending;
        if (candidate == null || candidate.token != token || candidate.revision != revision
                || !candidate.disk.equals(readDisk())) {
            throw new ConfigurationException(List.of("Configuration changed since preview. Run /edx reload preview again."));
        }
        backup();
        publish(candidate.files, candidate.disk);
        pending = null;
        return new Preview(revision, candidate.changes, restartRequired);
    }

    /** Independent GUI reviews do not replace another owner's pending console token. */
    public synchronized Preview applyReviewedReload(final ReviewedState reviewed) {
        final Map<String, String> disk = reviewedDisk(reviewed, ReviewPurpose.RELOAD);
        final Map<String, YamlConfiguration> files = parse(disk);
        final List<String> changes = changes(files);
        backup();
        publish(files, disk);
        pending = null;
        return new Preview(revision, changes, restartRequired);
    }

    private Map<String, String> readDisk() {
        try { transactions.requireReady(); }
        catch (java.io.IOException failure) { throw new ConfigurationException(List.of(failure.getMessage())); }
        final Map<String, String> disk = new LinkedHashMap<>();
        for (String resource : RESOURCES) {
            try {
                disk.put(resource, Files.readString(new File(plugin.getDataFolder(), resource).toPath(),
                        StandardCharsets.UTF_8));
            } catch (java.io.IOException exception) {
                throw new ConfigurationException(List.of(resource + ": " + exception.getMessage()));
            }
        }
        return disk;
    }

    private Map<String, YamlConfiguration> parse(final Map<String, String> disk) {
        final Map<String, YamlConfiguration> next = new LinkedHashMap<>();
        final List<String> errors = new ArrayList<>();
        for (String resource : RESOURCES) {
            try (InputStream stream = plugin.getResource(resource)) {
                if (stream == null) throw new java.io.IOException("Missing bundled resource");
                final YamlConfiguration yaml = new YamlConfiguration();
                yaml.loadFromString(disk.get(resource));
                final YamlConfiguration defaults = new YamlConfiguration();
                defaults.loadFromString(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
                if (resource.equals("modules/homes/menu.yml") && yaml.isSet("home-material")
                        && !yaml.isSet("entry-material")) {
                    yaml.set("entry-material", yaml.get("home-material"));
                }
                if (resource.equals("modules/moderation/cases.yml") && yaml.isSet("report-cooldown-seconds")
                        && (!yaml.isSet("report-rate-limit") || yaml.isConfigurationSection("report-rate-limit"))
                        && !yaml.isSet("report-rate-limit.window-seconds")) {
                    yaml.set("report-rate-limit.window-seconds", yaml.get("report-cooldown-seconds"));
                }
                validateTypes(resource, yaml, defaults, errors);
                // Bukkit getString(path, fallback) ignores setDefaults for missing leaf values.
                // Materialize only absent bundled leaves, preserving every explicit owner value.
                for (String key : defaults.getKeys(true)) {
                    if (!yaml.isSet(key) && !omittedCollectionEntry(yaml, key)
                            && !(defaults.get(key) instanceof org.bukkit.configuration.ConfigurationSection)) {
                        yaml.set(key, defaults.get(key));
                        yaml.setComments(key, defaults.getComments(key));
                        yaml.setInlineComments(key, defaults.getInlineComments(key));
                    }
                }
                yaml.setDefaults(defaults);
                // Minecraft renamed CHAIN to IRON_CHAIN. Preserve older owner layouts on
                // servers whose API no longer supplies the old material alias.
                for (String key : yaml.getKeys(true)) {
                    if ((key.endsWith("-material") || key.endsWith(".material"))
                            && "CHAIN".equalsIgnoreCase(yaml.getString(key, ""))) {
                        yaml.set(key, "IRON_CHAIN");
                    }
                }
                next.put(resource, yaml);
            } catch (java.io.IOException | org.bukkit.configuration.InvalidConfigurationException exception) {
                errors.add(safeParseProblem(resource, exception));
            }
        }
        if (!errors.isEmpty()) throw new ConfigurationException(errors);
        final List<String> findings = validate(next);
        findings.stream().filter(problem -> !advisory(problem)).forEach(errors::add);
        if (!errors.isEmpty()) throw new ConfigurationException(errors);
        return next;
    }

    private static String safeParseProblem(final String resource, final Exception failure) {
        // SnakeYAML's ordinary message embeds the offending source line. Never print a
        // database password or other secret just because its quotes/indentation are broken.
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof org.yaml.snakeyaml.error.MarkedYAMLException marked
                    && marked.getProblemMark() != null) {
                final var mark = marked.getProblemMark();
                return resource + ": malformed YAML at line " + (mark.getLine() + 1)
                        + ", column " + (mark.getColumn() + 1) + "; check quotes, brackets and indentation.";
            }
        }
        return resource + ": unable to load configuration (" + failure.getClass().getSimpleName() + ").";
    }

    private static boolean omittedCollectionEntry(YamlConfiguration yaml, String key) {
        String[] nested = key.split("\\.");
        if (nested.length >= 4 && (nested[0].equals("categories") && nested[2].equals("entries")
                || nested[0].equals("groups") && nested[2].equals("announcements"))) {
            String collection = nested[0] + '.' + nested[1] + '.' + nested[2];
            if (yaml.isSet(collection) && !yaml.isSet(collection + '.' + nested[3])) return true;
        }
        // An edited kit owns its tier/item collection. Do not silently recreate removed
        // bundled slots or a deleted tier when merging new configuration defaults.
        if (key.startsWith("kits.")) {
            String[] parts = key.split("\\.");
            if (parts.length >= 4 && parts[2].equals("tiers")) {
                String tiers = "kits." + parts[1] + ".tiers";
                if (yaml.isSet(tiers) && !yaml.isSet(tiers + "." + parts[3])) return true;
                if (parts.length >= 6 && parts[4].equals("items")) {
                    String items = tiers + "." + parts[3] + ".items";
                    if (yaml.isSet(items) && !yaml.isSet(items + "." + parts[5])) return true;
                }
            }
        }
        // Missing settings inside an existing entry get defaults, but explicitly owned lists of
        // entries do not grow new bundled punishments/worlds/ranks/prices on an upgrade.
        for (String collection : List.of("categories", "destinations", "punishments", "prices",
                "groups", "roles", "permission-templates", "escalation.offences", "kits", "rank-boosts")) {
            String prefix = collection + '.';
            if (key.startsWith(prefix) && yaml.isSet(collection)) {
                String suffix = key.substring(prefix.length());
                String child = suffix.contains(".") ? suffix.substring(0, suffix.indexOf('.')) : suffix;
                if (!yaml.isSet(prefix + child)) return true;
            }
        }
        return false;
    }

    private static boolean advisory(final String finding) {
        return finding.contains("unsafe ip-hash-salt") || finding.contains("has no prices")
                || finding.contains("has no announcement") || finding.contains("has no punishment");
    }

    private static void validateTypes(final String name, final YamlConfiguration yaml,
                                      final YamlConfiguration defaults, final List<String> errors) {
        for (String key : yaml.getKeys(true)) {
            final Object expected = defaults.get(key);
            final Object actual = yaml.get(key);
            final boolean bad = expected instanceof Boolean && !(actual instanceof Boolean)
                    || expected instanceof Number && !(actual instanceof Number)
                    || expected instanceof String text && !(actual instanceof String)
                       && !(actual instanceof Number && text.matches("[-+0-9.eE]+"))
                    || expected instanceof List<?> && !(actual instanceof List<?>)
                    || expected instanceof org.bukkit.configuration.ConfigurationSection
                       && !(actual instanceof org.bukkit.configuration.ConfigurationSection);
            if (bad) errors.add(name + " at " + key + ": wrong YAML value type (check quotes and indentation).");
            if (expected instanceof List<?> template && actual instanceof List<?> values && !template.isEmpty()) {
                final boolean strings = template.stream().allMatch(String.class::isInstance);
                final boolean integers = template.stream().allMatch(Integer.class::isInstance);
                if (strings && values.stream().anyMatch(value -> !(value instanceof String))
                        || integers && values.stream().anyMatch(value -> !(value instanceof Integer))) {
                    errors.add(name + " at " + key + ": list entries must all be " + (strings ? "text" : "integer slots") + ".");
                }
            }
        }
    }

    private List<String> changes(final Map<String, YamlConfiguration> next) {
        final List<String> changes = new ArrayList<>();
        next.forEach((name, yaml) -> {
            final YamlConfiguration previous = loaded.get(name);
            final Set<String> keys = new java.util.TreeSet<>(yaml.getKeys(true));
            if (previous != null) keys.addAll(previous.getKeys(true));
            for (String key : keys) {
                if (!yaml.isConfigurationSection(key)
                        && (previous == null || !Objects.equals(previous.get(key), yaml.get(key)))) {
                    changes.add(name + ":" + key); // Never expose secret values in previews or logs.
                }
            }
        });
        return List.copyOf(changes);
    }

    private static boolean needsRestart(final String change) {
        return RESTART_FILES.stream().anyMatch(file -> change.startsWith(file + ":"))
                || RESTART_KEYS.contains(change);
    }

    private void backup() {
        if (lastGood.isEmpty()) return;
        try {
            ConfigurationBackups.create(plugin.getDataFolder().toPath(), lastGood);
        } catch (java.io.IOException exception) {
            throw new ConfigurationException(List.of("Backup failed; nothing applied: " + exception.getMessage()));
        }
    }

    private void publish(final Map<String, YamlConfiguration> candidate, final Map<String, String> disk) {
        final List<String> changes = changes(candidate);
        final Map<String, YamlConfiguration> effective = new LinkedHashMap<>(candidate);
        if (!loaded.isEmpty()) {
            restartRequired = changes.stream().filter(ConfigurationManager::needsRestart).toList();
            for (String file : RESTART_FILES) effective.put(file, loaded.get(file));
            // The economy provider is selected only at startup. Do not pretend a reload replaced it.
            for (String setting : RESTART_KEYS) {
                String[] split = setting.split(":", 2);
                effective.get(split[0]).set(split[1], loaded.get(split[0]).get(split[1]));
            }
        }
        validationWarnings = validate(candidate).stream().filter(ConfigurationManager::advisory).toList();
        loaded = Collections.unmodifiableMap(effective);
        lastGood = Map.copyOf(disk);
        revision++;
        final SellPricing sellPricing = SellPricing.load(loaded.get(SellPricing.ECONOMY_FILE),
                loaded.get(SellPricing.SELL_PRICES_FILE), loaded.get(SellPricing.WORTH_FILE));
        published = new Published(revision, loaded, sellPricing);
        validationWarnings.forEach(message -> plugin.getLogger().warning(message));
        for (Runnable listener : reloadListeners) try { listener.run(); }
        catch (RuntimeException failure) { plugin.getLogger().warning("Configuration applied; a view refresh needs reopening: " + failure.getClass().getSimpleName()); }
    }

    private void migrateLegacyLayout() {
        for (final Map.Entry<String, String> mapping : LEGACY_LAYOUT.entrySet()) {
            final File target = new File(plugin.getDataFolder(), mapping.getKey());
            final File legacy = new File(plugin.getDataFolder(), mapping.getValue());
            if (target.isFile() || !legacy.isFile()) {
                continue;
            }
            // Parse the original before creating a replacement: a broken legacy file must never
            // be silently converted into an apparently successful default configuration.
            final YamlConfiguration previous = com.dravorax.essentialsdx.storage.AtomicYamlStore.load(legacy.toPath());
            plugin.saveResource(mapping.getKey(), false);
            final YamlConfiguration migrated = com.dravorax.essentialsdx.storage.AtomicYamlStore.load(target.toPath());
            for (final String key : previous.getKeys(true)) {
                if (!previous.isConfigurationSection(key)) {
                    migrated.set(key, previous.get(key));
                }
            }
            try {
                com.dravorax.essentialsdx.storage.AtomicYamlStore.write(target.toPath(), migrated.saveToString(), "configuration-save");
                plugin.getLogger().info("Migrated legacy configuration " + mapping.getValue()
                        + " to " + mapping.getKey() + ". The old file was left untouched.");
            } catch (final java.io.IOException exception) {
                throw new IllegalStateException("Could not migrate legacy configuration " + mapping.getValue(),
                        exception);
            }
        }
    }

    public YamlConfiguration file(final String path) {
        final YamlConfiguration configuration = published.files.get(path);
        if (configuration == null) {
            throw new IllegalArgumentException("Unknown configuration file: " + path);
        }
        return configuration;
    }

    /** Lock-free, consistent file/revision pair from one published immutable-by-convention snapshot. */
    public record FileSnapshot(long revision, YamlConfiguration file) { }
    public FileSnapshot fileSnapshot(String path) {
        final Published snapshot = published;
        final YamlConfiguration file = snapshot.files.get(path);
        if (file == null) throw new IllegalArgumentException("Unknown configuration file: " + path);
        return new FileSnapshot(snapshot.revision, file);
    }

    public List<String> validationWarnings() {
        return validationWarnings;
    }

    public synchronized void setAndSave(final String file, final String path, final Object value) {
        saveChanges(List.of(new Change(file, path, value)));
    }

    /** Call off-thread. Existing unapplied disk edits become an explicit part of this review. */
    public synchronized ReviewedState prepareReview() {
        final Map<String, String> disk = readDisk();
        final Map<String, YamlConfiguration> files = parse(disk);
        return new ReviewedState(this, revision, files, disk, changes(files));
    }

    public synchronized void saveReviewedChanges(final List<Change> edits, final ReviewedState reviewed) {
        saveChanges(edits, reviewedDisk(reviewed, ReviewPurpose.SETUP));
    }

    private enum ReviewPurpose {
        RELOAD("reload", "Click Check Again to review the current files."),
        SETUP("setup", "Reopen the setup wizard.");

        final String name;
        final String retry;

        ReviewPurpose(final String name, final String retry) {
            this.name = name;
            this.retry = retry;
        }
    }

    private Map<String, String> reviewedDisk(final ReviewedState reviewed, final ReviewPurpose purpose) {
        if (reviewed == null || reviewed.owner != this || revision != reviewed.revision) {
            throw new ConfigurationException(List.of("Runtime configuration changed since the " + purpose.name
                    + " review. " + purpose.retry));
        }
        final Map<String, String> current = readDisk();
        if (!current.equals(reviewed.disk)) {
            final List<String> changed = current.keySet().stream()
                    .filter(file -> !Objects.equals(current.get(file), reviewed.disk.get(file))).toList();
            throw new ConfigurationException(List.of("Files changed since the " + purpose.name + " review: "
                    + String.join(", ", changed) + ". " + purpose.retry));
        }
        return current;
    }

    /** One journal decision for wizard settings AND its location snapshot; call off-thread. */
    public synchronized void saveReviewedSetup(final List<Change> edits, final ReviewedState reviewed,
                                               final LocationRepository locations,
                                               final StoredLocation spawn, final StoredLocation firstSpawn,
                                               final StoredLocation expectedSpawn, final StoredLocation expectedFirst) {
        final Map<String, String> current = reviewedDisk(reviewed, ReviewPurpose.SETUP);
        if (spawn == null && firstSpawn == null) { saveChanges(edits, current); return; }
        if (!Objects.equals(reviewed.file("storage.yml").getString("storage.file"), file("storage.yml").getString("storage.file"))
                || edits.stream().anyMatch(edit -> edit.file.equals("storage.yml") && edit.path.equals("storage.file")))
            throw new ConfigurationException(List.of("Location storage path changed. Apply that change and restart before setting up spawns."));
        locations.saveSetupTransaction(spawn, firstSpawn, expectedSpawn, expectedFirst, location -> {
            if (RESOURCES.stream().anyMatch(resource -> resource.equalsIgnoreCase(location.path())))
                throw new ConfigurationException(List.of("Location storage must not overwrite a configuration file."));
            saveChanges(edits, current, location);
        });
    }

    public synchronized void saveReviewedChanges(final List<Change> edits, final long expectedRevision) {
        if (revision != expectedRevision) {
            throw new ConfigurationException(List.of("Configuration changed since review. Reopen the setup wizard."));
        }
        final Map<String, String> current = readDisk();
        if (!current.equals(lastGood)) {
            String changed = current.keySet().stream().filter(file -> !Objects.equals(current.get(file), lastGood.get(file)))
                    .sorted().collect(java.util.stream.Collectors.joining(", "));
            throw new ConfigurationException(List.of("Unapplied file edits exist in " + changed + ". Review them with /edx reload preview, "
                    + "then /edx reload confirm before reopening this editor."));
        }
        saveChanges(edits, current);
    }

    /** Validate the entire candidate before touching disk or swapping the live snapshot. */
    public synchronized void saveChanges(final List<Change> edits) {
        saveChanges(edits, readDisk());
    }

    private void saveChanges(final List<Change> edits, final Map<String, String> before) {
        saveChanges(edits, before, null);
    }

    private void saveChanges(final List<Change> edits, final Map<String, String> before,
                             final FileTransactionJournal.Change extra) {
        final Map<String, YamlConfiguration> next = parse(before);
        final Set<String> touched = new java.util.LinkedHashSet<>();
        for (Change edit : edits) {
            if (!next.containsKey(edit.file)) throw new ConfigurationException(List.of("Unknown file: " + edit.file));
            next.get(edit.file).set(edit.path, edit.value);
            touched.add(edit.file);
        }
        final Map<String, String> after = new LinkedHashMap<>(before);
        for (String name : touched) after.put(name, next.get(name).saveToString());
        final Map<String, YamlConfiguration> validated = parse(after);
        backup();
        final long started = System.nanoTime();
        boolean saved = false;
        try {
            final List<FileTransactionJournal.Change> writes = new ArrayList<>();
            for (String name : touched) writes.add(new FileTransactionJournal.Change(name, before.get(name), after.get(name)));
            if (extra != null) writes.add(extra);
            transactions.commit(writes);
            saved = true;
        } catch (java.io.IOException failure) {
            final var rejection = new ConfigurationException(List.of(failure.getMessage()));
            rejection.initCause(failure);
            throw rejection;
        } finally {
            com.dravorax.essentialsdx.diagnostics.OperationMetrics.named("configuration-save").record(System.nanoTime() - started, saved);
        }
        publish(validated, after);
        pending = null;
    }

    private List<String> validate(final Map<String, YamlConfiguration> files) {
        final List<String> warnings = new ArrayList<>();
        final YamlConfiguration core = files.get("config.yml");
        if (core.getInt("schema-version", -1) != 1) {
            warnings.add("Invalid config.yml setting schema-version; expected 1. Defaults remain in effect where needed.");
        }
        validateBoolean(core, "startup.console-colors", warnings, "config.yml");
        validateRange(core, "homes.default-limit", 0, 100, warnings, "config.yml");
        validateRange(core, "homes.maximum-configurable-limit", 1, 100, warnings, "config.yml");
        validateRange(core, "near.radius-blocks", 1, 10000, warnings, "config.yml");
        validateBoolean(core, "startup.console-banner", warnings, "config.yml");
        validateString(core, "branding.server-name", warnings, "config.yml");
        Object style = core.get("gui.style", "INVENTORY");
        if (!(style instanceof String mode) || !Set.of("INVENTORY", "DIALOG").contains(mode.toUpperCase(java.util.Locale.ROOT))) {
            warnings.add("config.yml gui.style must be INVENTORY or DIALOG.");
        }
        validateRange(core, "gui.dialog.rows-per-page", 4, 12, warnings, "config.yml");
        validateRange(core, "gui.dialog.columns", 1, 2, warnings, "config.yml");
        if (core.contains("gui.menus") && !core.isConfigurationSection("gui.menus")) {
            warnings.add("config.yml gui.menus must be a mapping.");
        }
        var screens = core.getConfigurationSection("gui.menus");
        if (screens != null) {
            for (String screen : screens.getKeys(false)) {
                String path = "gui.menus." + screen;
                if (!screen.matches("[a-z0-9-]{1,64}") || !core.isConfigurationSection(path)) {
                    warnings.add("config.yml " + path + " must be a named menu mapping.");
                    continue;
                }
                Object chosen = core.get(path + ".style");
                if (chosen != null && (!(chosen instanceof String ch) || !(ch.equalsIgnoreCase("INVENTORY") || ch.equalsIgnoreCase("DIALOG"))))
                    warnings.add("config.yml " + path + ".style must be INVENTORY or DIALOG.");
                if (core.contains(path + ".dialog.rows-per-page")) validateRange(core, path + ".dialog.rows-per-page", 4, 12, warnings, "config.yml");
                if (core.contains(path + ".dialog.columns"))
                    validateRange(core, path + ".dialog.columns", 1, screen.equals("homes-icon-picker") ? 4 : 2, warnings, "config.yml");
                for (String form : java.util.List.of("dialog", "inventory")) {
                    String base = path + "." + form;
                    if (core.contains(base + ".title") && !core.isString(base + ".title"))
                        warnings.add("config.yml " + base + ".title must be text.");
                    var slotOverrides = core.getConfigurationSection(base + ".slots");
                    if (core.contains(base + ".slots") && slotOverrides == null)
                        warnings.add("config.yml " + base + ".slots must be a mapping.");
                    if (slotOverrides != null) for (String slot : slotOverrides.getKeys(false)) {
                        if (!slot.matches("0|[1-9]|[1-4][0-9]|5[0-3]") || !slotOverrides.isConfigurationSection(slot)) {
                            warnings.add("config.yml " + base + ".slots." + slot + " must name an inventory slot 0..53.");
                            continue;
                        }
                        String key = slot + ".hover";
                        if (slotOverrides.contains(key) && (!slotOverrides.isList(key)
                                || slotOverrides.getList(key).stream().anyMatch(line -> !(line instanceof String))))
                            warnings.add("config.yml " + base + ".slots." + key + " must be a list of text.");
                        for (String label : java.util.List.of("label", "secondary-label")) {
                            if (slotOverrides.contains(slot + "." + label) && !slotOverrides.isString(slot + "." + label))
                                warnings.add("config.yml " + base + ".slots." + slot + "." + label + " must be text.");
                        }
                    }
                }
            }
        }

        final String homeMenuPath = "modules/homes/menu.yml";
        final var homeMenu = files.get(homeMenuPath);
        final String gridPath = "home-icons.dialog-grid.";
        validateRange(homeMenu, gridPath + "columns", 1, 4, warnings, homeMenuPath);
        validateRange(homeMenu, gridPath + "button-width", 64, 220, warnings, homeMenuPath);
        validateRange(homeMenu, gridPath + "input-width", 128, 360, warnings, homeMenuPath);

        warnings.addAll(com.dravorax.essentialsdx.menu.StatsMenuController.validate(files.get("modules/stats/config.yml")));
        final String leaderboardConfig = "modules/leaderboards/config.yml";
        final String leaderboardMenu = "modules/leaderboards/menu.yml";
        final var leaderboards = files.get(leaderboardConfig);
        validateBoolean(leaderboards, "enabled", warnings, leaderboardConfig);
        validateBoolean(leaderboards, "commands.leaderboards", warnings, leaderboardConfig);
        validateRange(leaderboards, "rows", 1, 100, warnings, leaderboardConfig);
        validateRange(leaderboards, "cache-seconds", 5, 300, warnings, leaderboardConfig);
        final var boardPresentation = files.get(leaderboardMenu);
        validateRange(boardPresentation, "dialog-page-size", 1, 12, warnings, leaderboardMenu);
        for (String key : List.of("title", "rank-title", "loading-title", "dialog-row", "entry-name", "empty-name")) {
            validateString(boardPresentation, key, warnings, leaderboardMenu);
        }
        for (String key : List.of("dialog-profile", "dialog-row")) {
            validateString(files.get("modules/stats/menu.yml"), key, warnings, "modules/stats/menu.yml");
        }
        for (var metric : com.dravorax.essentialsdx.leaderboard.LeaderboardMetric.values()) {
            validateBoolean(leaderboards, "categories." + metric.key(), warnings, leaderboardConfig);
        }
        com.dravorax.essentialsdx.settings.PlayerPreferences.validate(files.get("modules/settings/config.yml"), warnings);

        final YamlConfiguration appearance = files.get("appearance.yml");
        validateBoolean(appearance, "typography.small-caps", warnings, "appearance.yml");
        validateBoolean(appearance, "typography.console-small-caps", warnings, "appearance.yml");
        validateBoolean(appearance, "sounds.enabled", warnings, "appearance.yml");
        final double volume = appearance.getDouble("sounds.volume-multiplier", 1.0);
        if (!Double.isFinite(volume) || volume < 0 || volume > 2) {
            warnings.add("appearance.yml sounds.volume-multiplier must be between 0 and 2.");
        }
        for (final String color : List.of("red", "green", "orange", "lime", "muted", "heading", "body", "action", "aqua", "title")) {
            if (!appearance.getString("palette." + color, "").matches("#[0-9a-fA-F]{6}")) {
                warnings.add("appearance.yml palette." + color + " must be a #RRGGBB color.");
            }
        }
        final String workstationFile = "modules/workstations/config.yml";
        final YamlConfiguration workstations = files.get(workstationFile);
        validateBoolean(workstations, "enabled", warnings, workstationFile);
        validateBoolean(workstations, "show-opening-message", warnings, workstationFile);
        for (final String station : List.of("workbench", "anvil", "grindstone", "smithingtable", "loom", "enchantingtable")) {
            validateBoolean(workstations, "commands." + station, warnings, workstationFile);
            validateBoolean(workstations, "stations." + station + ".enabled", warnings, workstationFile);
            validateString(workstations, "stations." + station + ".title", warnings, workstationFile);
        }

        final YamlConfiguration teleport = files.get("modules/teleport/config.yml");
        validateBoolean(teleport, "enabled", warnings, "modules/teleport/config.yml");
        validateRange(teleport, "delay-seconds", 0, 300, warnings, "modules/teleport/config.yml");
        validateBoolean(teleport, "allow-delay-bypass", warnings, "modules/teleport/config.yml");
        validateBoolean(teleport, "countdown.sound", warnings, "modules/teleport/config.yml");
        validateChoice(teleport, "countdown.display", Set.of("TITLE", "ACTION_BAR", "CHAT", "NONE"), warnings, "modules/teleport/config.yml");
        for (String module : List.of("teleport", "homes", "warps", "rtp", "spawn", "hub", "utility")) {
            String file = "modules/" + module + "/config.yml";
            for (String prefix : module.equals("teleport") ? List.of("tpa.teleport", "back.teleport") : List.of("teleport")) {
                validateRange(files.get(file), prefix + ".delay-seconds", -1, 300, warnings, file);
                validateChoice(files.get(file), prefix + ".countdown-display", Set.of("INHERIT", "TITLE", "ACTION_BAR", "CHAT", "NONE"), warnings, file);
            }
        }
        validateRange(teleport, "tpa.request-expiry-seconds", 5, 3600, warnings,
                "modules/teleport/config.yml");
        validateBoolean(teleport, "cancel-on-movement", warnings, "modules/teleport/config.yml");
        validateBoolean(teleport, "combat.enabled", warnings, "modules/teleport/config.yml");
        validateRange(teleport, "combat.tag-seconds", 1, 3600, warnings, "modules/teleport/config.yml");
        final Object combatReasons = teleport.get("combat.blocked-reasons");
        if (!(combatReasons instanceof List<?> reasons) || reasons.size() > 128
                || reasons.stream().anyMatch(reason -> !(reason instanceof String value)
                || !value.matches("[a-z][a-z0-9-]{0,63}"))) {
            warnings.add("Invalid modules/teleport/config.yml at combat.blocked-reasons; "
                    + "expected a list of at most 128 lowercase teleport reason IDs, or [].");
        }
        validateDecimalRange(teleport, "movement-cancellation.horizontal-epsilon-blocks", 0.0, 2.0,
                warnings, "modules/teleport/config.yml");
        validateDecimalRange(teleport, "movement-cancellation.vertical-epsilon-blocks", 0.0, 2.0,
                warnings, "modules/teleport/config.yml");
        validateBoolean(teleport, "safety-checks", warnings, "modules/teleport/config.yml");
        final var homeSafety = files.get("modules/homes/config.yml");
        validateBoolean(homeSafety, "safe-recovery.enabled", warnings, "modules/homes/config.yml");
        validateRange(homeSafety, "safe-recovery.horizontal-radius", 0, 4, warnings, "modules/homes/config.yml");
        validateRange(homeSafety, "safe-recovery.vertical-radius", 0, 4, warnings, "modules/homes/config.yml");
        validateRange(homeSafety, "safe-recovery.maximum-checks", 1, 128, warnings, "modules/homes/config.yml");

        final YamlConfiguration rtp = files.get("modules/rtp/config.yml");
        validateBoolean(rtp, "enabled", warnings, "modules/rtp/config.yml");
        validateBoolean(rtp, "spigot.require-pre-generated-neighborhood", warnings, "modules/rtp/config.yml");
        validateRange(rtp, "minimum-radius", 0, 30_000_000, warnings, "modules/rtp/config.yml");
        validateRange(rtp, "maximum-radius", 1, 30_000_000, warnings, "modules/rtp/config.yml");
        validateRange(rtp, "maximum-attempts", 1, 128, warnings, "modules/rtp/config.yml");
        validateRange(rtp, "search.maximum-concurrent", 1, 128, warnings, "modules/rtp/config.yml");
        validateRange(rtp, "search.timeout-seconds", 5, 120, warnings, "modules/rtp/config.yml");
        validateRange(rtp, "cooldown-seconds", 0, 86_400, warnings, "modules/rtp/config.yml");
        validateBoolean(rtp, "world-selection-menu", warnings, "modules/rtp/config.yml");
        validateString(rtp, "default-destination", warnings, "modules/rtp/config.yml");
        if (rtp.getInt("minimum-radius", 500) >= rtp.getInt("maximum-radius", 5000)) {
            warnings.add("Invalid modules/rtp/config.yml radii: maximum-radius must be greater than minimum-radius.");
        }
        final YamlConfiguration rtpWorlds = files.get("modules/rtp/worlds.yml");
        final org.bukkit.configuration.ConfigurationSection destinations =
                rtpWorlds.getConfigurationSection("destinations");
        if (destinations == null || destinations.getKeys(false).isEmpty()) {
            warnings.add("modules/rtp/worlds.yml must define at least one destination.");
        } else {
            int enabledDestinations = 0;
            for (final String id : destinations.getKeys(false)) {
                final String base = "destinations." + id + '.';
                validateBoolean(rtpWorlds, base + "enabled", warnings, "modules/rtp/worlds.yml");
                if (rtpWorlds.getBoolean(base + "enabled", true)) enabledDestinations++;
                validateString(rtpWorlds, base + "world", warnings, "modules/rtp/worlds.yml");
                validateRange(rtpWorlds, base + "minimum-radius", 0, 30_000_000,
                        warnings, "modules/rtp/worlds.yml");
                validateRange(rtpWorlds, base + "maximum-radius", 1, 30_000_000,
                        warnings, "modules/rtp/worlds.yml");
                validateRange(rtpWorlds, base + "maximum-attempts", 1, 128,
                        warnings, "modules/rtp/worlds.yml");
                validateRange(rtpWorlds, base + "cooldown-seconds", 0, 86_400,
                        warnings, "modules/rtp/worlds.yml");
                validateRange(rtpWorlds, base + "slot", 0, 53,
                        warnings, "modules/rtp/worlds.yml");
                validateRange(rtpWorlds, base + "minimum-y", -2048, 4096,
                        warnings, "modules/rtp/worlds.yml");
                validateRange(rtpWorlds, base + "maximum-y", -2048, 4096,
                        warnings, "modules/rtp/worlds.yml");
                if (rtpWorlds.getInt(base + "minimum-radius", rtp.getInt("minimum-radius", 500))
                        >= rtpWorlds.getInt(base + "maximum-radius", rtp.getInt("maximum-radius", 5000))) {
                    warnings.add("Invalid radii for RTP destination " + id
                            + ": maximum-radius must be greater than minimum-radius.");
                }
                if (rtpWorlds.getInt(base + "minimum-y", -64)
                        > rtpWorlds.getInt(base + "maximum-y", 320)) {
                    warnings.add("Invalid vertical range for RTP destination " + id
                            + ": minimum-y exceeds maximum-y.");
                }
            }
            // A selector reserves one control for Close. Count all enabled profiles,
            // including currently unloaded or permission-locked worlds, so a later
            // world load or permission grant cannot overflow an accepted layout.
            final int menuSize = files.get("modules/rtp/menu.yml").getInt("size", -1);
            if (menuSize >= 27 && menuSize <= 54 && menuSize % 9 == 0
                    && enabledDestinations > menuSize - 1) {
                warnings.add("modules/rtp/worlds.yml at destinations: " + enabledDestinations
                        + " enabled profiles exceed the " + (menuSize - 1)
                        + " destination slots available with modules/rtp/menu.yml at size: " + menuSize
                        + ". One slot is reserved for Close; disable profiles or increase size (maximum 54).");
            }
        }

        for (final String module : List.of("homes", "warps", "spawn", "messaging", "utility", "items",
                "economy", "trade", "inventoryrestore", "moderation", "staff", "vanish", "player", "nicknames", "afk", "joinquit",
                "announcements", "countdown", "hub", "network", "antiabuse")) {
            final String path = "modules/" + module + "/config.yml";
            validateBoolean(files.get(path), "enabled", warnings, path);
            validateCommandSwitches(files.get(path), warnings, path);
        }
        validateBoolean(files.get("modules/homes/config.yml"), "open-menu-when-no-name", warnings,
                "modules/homes/config.yml");
        validateBoolean(files.get("modules/warps/config.yml"), "open-menu-when-no-name", warnings,
                "modules/warps/config.yml");
        validateBoolean(files.get("modules/messaging/config.yml"), "private-messages", warnings,
                "modules/messaging/config.yml");
        validateBoolean(files.get("modules/messaging/config.yml"), "ignore", warnings,
                "modules/messaging/config.yml");
        final YamlConfiguration spawn = files.get("modules/spawn/config.yml");
        validateBoolean(spawn, "first-join.enabled", warnings, "modules/spawn/config.yml");
        validateBoolean(spawn, "first-join.fallback-to-regular-spawn", warnings,
                "modules/spawn/config.yml");
        validateChoice(spawn, "returning-players.mode", Set.of("KEEP_LOCATION", "SPAWN", "FIRST_SPAWN"),
                warnings, "modules/spawn/config.yml");
        validateBoolean(spawn, "returning-players.fallback-to-regular-spawn", warnings,
                "modules/spawn/config.yml");
        validateRange(spawn, "join-teleport-delay-ticks", 1, 100, warnings, "modules/spawn/config.yml");
        validateBoolean(files.get("modules/player/config.yml"), "help-gui", warnings, "modules/player/config.yml");
        validateBoolean(files.get("modules/player/config.yml"), "admin-help-gui", warnings, "modules/player/config.yml");
        validateBoolean(files.get("modules/player/help-menu.yml"), "include-command-index", warnings,
                "modules/player/help-menu.yml");
        validateBoolean(files.get("modules/economy/config.yml"), "selling.enabled", warnings,
                "modules/economy/config.yml");
        final var economy = files.get("modules/economy/config.yml");
        validateChoice(economy, "mode", Set.of("AUTO", "BUILTIN"), warnings, "modules/economy/config.yml");
        validateRange(economy, "decimal-places", 0, 8, warnings, "modules/economy/config.yml");
        try {
            java.math.BigDecimal starting = configuredAmount(economy.getString("starting-balance"));
            java.math.BigDecimal maximum = configuredAmount(economy.getString("maximum-balance"));
            for (String key : List.of("starting-balance", "maximum-balance", "minimum-payment", "payment-confirm-above")) {
                var amount = configuredAmount(economy.getString(key));
                if (amount.signum() < 0 || amount.precision() > 38 || amount.scale() > 8
                        || amount.precision() - amount.scale() > 30)
                    warnings.add("modules/economy/config.yml: " + key + " must be non-negative with at most 30 integer and 8 decimal digits.");
            }
            if (starting.compareTo(maximum) > 0 || maximum.signum() <= 0)
                warnings.add("modules/economy/config.yml: starting-balance must not exceed a positive maximum-balance.");
        } catch (IllegalArgumentException | ArithmeticException failure) {
            warnings.add("modules/economy/config.yml: balance/payment values must be finite decimal numbers.");
        }
        validateBoolean(files.get("modules/economy/config.yml"), "selling.open-menu-on-sell", warnings,
                "modules/economy/config.yml");
        validateBoolean(files.get("modules/economy/config.yml"), "selling.sellall-enabled", warnings,
                "modules/economy/config.yml");
        validateBoolean(files.get("modules/economy/config.yml"), "selling.protect-custom-items", warnings,
                "modules/economy/config.yml");
        validateChoice(files.get("modules/economy/config.yml"), "selling.price-source",
                Set.of("ESSENTIALSDX", "DISABLED"), warnings, "modules/economy/config.yml");
        validateBoolean(files.get("modules/economy/sell-prices.yml"), "enabled", warnings,
                "modules/economy/sell-prices.yml");
        validatePrices(files.get(SellPricing.SELL_PRICES_FILE), SellPricing.SELL_PRICES_FILE, false, warnings);
        String tradeFile = "modules/trade/config.yml";
        var trade = files.get(tradeFile);
        validateRange(trade,"confirmation-seconds",2,15,warnings,tradeFile);
        validateRange(trade,"request-seconds",5,300,warnings,tradeFile);
        validateRange(trade,"timeout-seconds",30,900,warnings,tradeFile);
        validateRange(trade,"cooldown-seconds",1,60,warnings,tradeFile);
        validateRange(trade,"distance",0,10000,warnings,tradeFile);
        validateBoolean(trade,"sneak-right-click",warnings,tradeFile);
        validateString(trade,"invitation",warnings,tradeFile);
        for (String key : List.of("blocked-items","disabled-worlds")) {
            if (!trade.isList(key) || trade.getList(key,List.of()).stream().anyMatch(value -> !(value instanceof String)))
                warnings.add(tradeFile + " at " + key + ": expected a list of names.");
        }
        for (String name : trade.getStringList("blocked-items")) {
            var material = org.bukkit.Material.matchMaterial(name);
            if (!name.matches("[a-zA-Z0-9_]+") || material == null || material.isAir() || !material.isItem())
                warnings.add(tradeFile + " at blocked-items: unknown item " + name);
        }
        String restoreFile = "modules/inventoryrestore/config.yml";
        var restore = files.get(restoreFile);
        validateRange(restore,"periodic-minutes",0,1440,warnings,restoreFile);
        validateRange(restore,"max-per-player",5,500,warnings,restoreFile);
        validateRange(restore,"retention-days",1,365,warnings,restoreFile);
        for (String trigger : List.of("death","join","quit","ender_chest"))
            validateBoolean(restore,"capture." + trigger,warnings,restoreFile);
        final var worth = files.get(SellPricing.WORTH_FILE);
        validateBoolean(worth, "enabled", warnings, SellPricing.WORTH_FILE);
        validatePrices(worth, SellPricing.WORTH_FILE, true, warnings);
        final String worthLore = worth.getString("lore", "");
        if (worthLore.length() > 256 || worthLore.contains("\n") || worthLore.contains("\r")
                || !worthLore.contains("<value>")) {
            warnings.add(SellPricing.WORTH_FILE + " at lore: expected one line of at most 256 characters containing <value>.");
        }

        final YamlConfiguration storage = files.get("storage.yml");
        validateChoice(storage, "storage.type", Set.of("YAML"), warnings, "storage.yml");
        validateString(storage, "storage.file", warnings, "storage.yml");
        validateString(storage, "storage.economy-file", warnings, "storage.yml");
        validateString(storage, "storage.moderation-file", warnings, "storage.yml");
        validateString(storage, "storage.profiles-file", warnings, "storage.yml");
        StoragePathPolicy.validate(plugin.getDataFolder().toPath(), storage, RESOURCES, warnings);
        final String speedsFile = "modules/utility/speeds.yml";
        final YamlConfiguration speeds = files.get(speedsFile);
        for (String key : List.of("enabled", "persistence-enabled", "restore-on-join", "restore-requires-permission"))
            validateBoolean(speeds, key, warnings, speedsFile);
        validateRange(speeds, "maximum-walk-level", 1, 10, warnings, speedsFile);
        validateRange(speeds, "maximum-fly-level", 1, 10, warnings, speedsFile);
        validateChoice(storage, "economy.backend", Set.of("YAML", "SQLITE", "POSTGRESQL"), warnings, "storage.yml");
        validateRange(storage, "economy.pool-size", 1, 16, warnings, "storage.yml");
        validateRange(storage, "profiles.checkpoint-seconds", 10, 300, warnings, "storage.yml");
        validateRange(storage, "economy.postgresql.port", 1, 65535, warnings, "storage.yml");
        validateChoice(storage, "economy.postgresql.ssl-mode", Set.of("VERIFY-FULL", "DISABLE"), warnings, "storage.yml");
        if (!storage.getString("economy.postgresql.host", "").matches("[a-zA-Z0-9.-]+"))
            warnings.add("storage.yml economy.postgresql.host must be a hostname or IPv4 address.");
        if (!storage.getString("economy.postgresql.database", "").matches("[a-zA-Z0-9_-]{1,63}"))
            warnings.add("storage.yml economy.postgresql.database is invalid.");

        validateRange(files.get("modules/afk/config.yml"), "timeout-seconds", 30, 86_400,
                warnings, "modules/afk/config.yml");
        validateRange(files.get("modules/nicknames/config.yml"), "maximum-visible-length", 3, 64,
                warnings, "modules/nicknames/config.yml");
        validateRange(files.get("modules/announcements/config.yml"), "interval-seconds", 15, 86_400,
                warnings, "modules/announcements/config.yml");
        validateAnnouncements(files.get("modules/announcements/content.yml"), warnings);
        final var broadcast = files.get("modules/announcements/broadcast.yml");
        for (String key : List.of("fade-in", "stay", "fade-out"))
            validateRange(broadcast, key, 0, 1200, warnings, "modules/announcements/broadcast.yml");
        validateDecimalRange(broadcast, "volume", 0, 2, warnings, "modules/announcements/broadcast.yml");
        validateDecimalRange(broadcast, "pitch", 0.5, 2, warnings, "modules/announcements/broadcast.yml");
        final var countdown = files.get("modules/countdown/config.yml");
        validateChoice(countdown, "audience", Set.of("ALL", "SELF"), warnings, "modules/countdown/config.yml");
        validateRange(countdown, "maximum-seconds", 0, 3600, warnings, "modules/countdown/config.yml");
        validateRange(countdown, "default-seconds", 0, countdown.getInt("maximum-seconds", 300), warnings, "modules/countdown/config.yml");
        validateRange(countdown, "stay-ticks", 20, 100, warnings, "modules/countdown/config.yml");
        validateRange(countdown, "fade-out-ticks", 0, 40, warnings, "modules/countdown/config.yml");
        validateRange(countdown, "sound-final-seconds", 0, 3600, warnings, "modules/countdown/config.yml");
        validateDecimalRange(countdown, "volume", 0, 2, warnings, "modules/countdown/config.yml");
        validateDecimalRange(countdown, "pitch", 0.5, 2, warnings, "modules/countdown/config.yml");
        final var baltop = files.get("modules/economy/baltop-menu.yml");
        validateRange(baltop, "size", 27, 54, warnings, "modules/economy/baltop-menu.yml");
        validateRange(baltop, "dialog-page-size", 1, 12, warnings, "modules/economy/baltop-menu.yml");
        validateRange(baltop, "cache-seconds", 0, 60, warnings, "modules/economy/baltop-menu.yml");
        for (String key : List.of("dialog-row", "dialog-empty")) {
            validateString(baltop, key, warnings, "modules/economy/baltop-menu.yml");
        }
        if (baltop.getInt("size") % 9 != 0) warnings.add("modules/economy/baltop-menu.yml at size: expected a multiple of 9.");
        validateRange(economy, "baltop-size", 1, 100, warnings, "modules/economy/config.yml");
        validateDecimalRange(baltop, "sound-volume", 0, 2, warnings, "modules/economy/baltop-menu.yml");
        validateDecimalRange(baltop, "sound-pitch", 0.5, 2, warnings, "modules/economy/baltop-menu.yml");
        validateChoice(files.get("modules/hub/config.yml"), "mode", Set.of("SPAWN", "WARP", "PROXY"),
                warnings, "modules/hub/config.yml");
        validateRange(files.get("modules/antiabuse/config.yml"), "command-rate.maximum", 1, 100,
                warnings, "modules/antiabuse/config.yml");
        validateRange(files.get("modules/antiabuse/config.yml"), "chat-rate.maximum", 1, 100,
                warnings, "modules/antiabuse/config.yml");
        validateRange(files.get("modules/antiabuse/config.yml"), "tpa-rate.maximum", 1, 100,
                warnings, "modules/antiabuse/config.yml");
        validateRange(files.get("modules/antiabuse/config.yml"), "msg-rate.maximum", 1, 100,
                warnings, "modules/antiabuse/config.yml");
        validateRange(files.get("modules/antiabuse/config.yml"),
                "login-command-protection.grace-seconds", 0, 30,
                warnings, "modules/antiabuse/config.yml");
        final var time = files.get("modules/time/config.yml");
        try { com.dravorax.essentialsdx.regional.RegionalSettings.parse(files.get("modules/multiregion/config.yml")); }
        catch (IllegalArgumentException failure) { warnings.add("modules/multiregion/config.yml: " + failure.getMessage()); }
        validateBoolean(time, "enabled", warnings, "modules/time/config.yml");
        for (String preset : List.of("day", "night", "afternoon")) {
            validateBoolean(time, "commands." + preset, warnings, "modules/time/config.yml");
            validateRange(time, "presets." + preset, 0, 23999, warnings, "modules/time/config.yml");
        }
        if (!(time.get("allowed-worlds") instanceof List<?> worlds) || worlds.stream().anyMatch(value -> !(value instanceof String text) || text.isBlank()))
            warnings.add("modules/time/config.yml at allowed-worlds: expected a list of non-blank world names, or [].");
        final YamlConfiguration utility = files.get("modules/utility/config.yml");
        validateChoice(utility, "restart.mode", Set.of("NATIVE", "EXTERNAL"), warnings, "modules/utility/config.yml");
        for (String key : List.of("restart.external-restart-confirmed", "restart.chat-enabled", "restart.title.enabled", "restart.sound.enabled"))
            validateBoolean(utility, key, warnings, "modules/utility/config.yml");
        for (String key : List.of("title", "subtitle", "final-title", "final-subtitle"))
            validateString(utility, "restart.title." + key, warnings, "modules/utility/config.yml");
        validateString(utility, "restart.sound.name", warnings, "modules/utility/config.yml");
        validateRange(utility, "restart.title.stay-ticks", 20, 100, warnings, "modules/utility/config.yml");
        validateRange(utility, "restart.title.fade-out-ticks", 0, 40, warnings, "modules/utility/config.yml");
        validateRange(utility, "restart.confirmation-seconds", 5, 60,
                warnings, "modules/utility/config.yml");
        validateRange(utility, "restart.countdown-seconds", 0, 60,
                warnings, "modules/utility/config.yml");
        validateString(utility, "restart.broadcast-message", warnings, "modules/utility/config.yml");
        validatePunishments(files.get("modules/moderation/config.yml"), warnings);
        validateModerationPolicy(files.get("modules/moderation/policy.yml"), warnings);
        validateBoolean(files.get("modules/moderation/cases.yml"), "enabled", warnings, "modules/moderation/cases.yml");
        validateRange(files.get("modules/moderation/cases.yml"), "report-rate-limit.maximum", 1, 100, warnings, "modules/moderation/cases.yml");
        validateRange(files.get("modules/moderation/cases.yml"), "report-rate-limit.window-seconds", 1, 86400, warnings, "modules/moderation/cases.yml");
        validateBoolean(files.get("modules/moderation/case-menu.yml"), "enabled", warnings, "modules/moderation/case-menu.yml");
        validateBoolean(files.get("modules/moderation/case-menu.yml"), "visit-enabled", warnings, "modules/moderation/case-menu.yml");
        validateBoolean(files.get("modules/moderation/case-menu.yml"), "player-heads", warnings, "modules/moderation/case-menu.yml");
        validateRange(files.get("modules/moderation/case-menu.yml"), "size", 36, 54, warnings, "modules/moderation/case-menu.yml");
        for (String action : List.of("assign", "note", "evidence", "appeal", "close", "reopen"))
            validateBoolean(files.get("modules/moderation/case-menu.yml"), "actions." + action, warnings, "modules/moderation/case-menu.yml");
        for (String title : List.of("detail-title", "audit-title", "text-title", "review-title", "loading-title", "input-title"))
            validateString(files.get("modules/moderation/case-menu.yml"), title, warnings, "modules/moderation/case-menu.yml");
        final String salt = files.get("modules/moderation/config.yml")
                .getString("ip-hash-salt", "CHANGE-ME-before-production");
        if (salt.startsWith("CHANGE-ME") || salt.length() < 16) {
            warnings.add("modules/moderation/config.yml uses an unsafe ip-hash-salt; set a private value "
                    + "of at least 16 characters before production.");
        }

        final YamlConfiguration integrations = files.get("integrations.yml");
        validateChoice(integrations, "multiregiondx.mode", Set.of("AUTO", "STANDALONE"),
                warnings, "integrations.yml");
        validateBoolean(integrations, "placeholderapi.enabled", warnings, "integrations.yml");

        for (final String menu : List.of("modules/core/admin-menu.yml", "modules/core/reload-menu.yml",
                "modules/homes/menu.yml", "modules/warps/menu.yml",
                "modules/rtp/menu.yml", "modules/teleport/tpa-menu.yml",
                "modules/moderation/punish-menu.yml", "modules/joinquit/welcome-menu.yml",
                "modules/moderation/history-menu.yml",
                "modules/moderation/case-menu.yml",
                "modules/player/help-menu.yml", "modules/player/player-help-menu.yml")) {
            final int size = files.get(menu).getInt("size", -1);
            if (size < (menu.equals("modules/moderation/case-menu.yml") ? 36 : 27) || size > 54 || size % 9 != 0) {
                warnings.add("Invalid value in " + menu + " at size; expected "
                        + (menu.equals("modules/moderation/case-menu.yml") ? "36, 45, or 54." : "27, 36, 45, or 54."));
            }
            if (menu.equals("modules/moderation/punish-menu.yml")) {
                validateString(files.get(menu), "title-categories", warnings, menu);
                validateString(files.get(menu), "title-reasons", warnings, menu);
                validateString(files.get(menu), "title-confirm", warnings, menu);
            } else {
                validateString(files.get(menu), "title", warnings, menu);
            }
        }
        validateString(files.get("modules/economy/sell-menu.yml"), "title", warnings, "modules/economy/sell-menu.yml");
        // An explicitly empty prefix/body intentionally suppresses branding/the message.
        files.forEach((name, yaml) -> validateVisualValues(name, yaml, warnings));
        warnings.addAll(com.dravorax.essentialsdx.kits.KitCatalog.validate(
                files.get("modules/kits/config.yml"), files.get("modules/kits/definitions.yml")));
        if(files.get("modules/core/reload-menu.yml").getInt("size",54)!=54)warnings.add("modules/core/reload-menu.yml: size must be 54 for its review controls");
        var warpMenu=files.get("modules/warps/menu.yml");
        for(String key:List.of("show-unlisted","hide-locked","center-small-menus","refresh-button"))validateBoolean(warpMenu,key,warnings,"modules/warps/menu.yml");
        var warpCards=warpMenu.getConfigurationSection("destinations");
        if(warpMenu.contains("destinations")&&warpCards==null)warnings.add("modules/warps/menu.yml: destinations must be a mapping (use {})");
        if(warpCards!=null)for(String name:warpCards.getKeys(false)) {
            String path="destinations."+name+".";
            if(!com.dravorax.essentialsdx.util.NamePolicy.validDestinationName(name)||!name.equals(name.toLowerCase(java.util.Locale.ROOT)))
                warnings.add("modules/warps/menu.yml: destination IDs must use the saved lowercase warp name");
            if(!warpMenu.isConfigurationSection("destinations."+name)){warnings.add("modules/warps/menu.yml: each destination must be a mapping");continue;}
            for(String key:List.of("name","material","permission"))if(warpMenu.contains(path+key))validateString(warpMenu,path+key,warnings,"modules/warps/menu.yml");
            if(warpMenu.contains(path+"enabled"))validateBoolean(warpMenu,path+"enabled",warnings,"modules/warps/menu.yml");
            if(warpMenu.contains(path+"lore")&&(!warpMenu.isList(path+"lore")||warpMenu.getList(path+"lore",List.of()).stream().anyMatch(value->!(value instanceof String))))
                warnings.add("modules/warps/menu.yml: destination lore must be a list of text lines");
            if(warpMenu.contains(path+"order")&&!(warpMenu.get(path+"order") instanceof Integer))warnings.add("modules/warps/menu.yml: destination order must be a whole number");
        }
        warnings.addAll(com.dravorax.essentialsdx.kits.KitCommandRewards.validate(files.get("modules/kits/rewards.yml")));
        validateChoice(files.get("modules/kits/menu.yml"), "primary-action", Set.of("PREVIEW", "CLAIM"), warnings, "modules/kits/menu.yml");
        for (String file : List.of("modules/maintenance/config.yml", "modules/ipbans/config.yml")) {
            validateBoolean(files.get(file), "enabled", warnings, file);
            validateString(files.get(file), "login-message", warnings, file);
        }
        validateBoolean(files.get("modules/maintenance/config.yml"), "commands.maintenance", warnings, "modules/maintenance/config.yml");
        for (String command : List.of("banip", "unbanip")) validateBoolean(files.get("modules/ipbans/config.yml"), "commands." + command, warnings, "modules/ipbans/config.yml");
        var maintenance = files.get("modules/maintenance/config.yml");
        if (!maintenance.isList("allowed-names")) warnings.add("modules/maintenance/config.yml: allowed-names must be an in-game-name list (use [])");
        if (maintenance.getList("allowed-names",List.of()).size()>10000) warnings.add("modules/maintenance/config.yml: maximum10000 allowed names");
        for(Object raw:maintenance.getList("allowed-names",List.of()))
            if(!(raw instanceof String name)||!com.dravorax.essentialsdx.access.AccessRepository.validPlayerName(name))
                warnings.add("modules/maintenance/config.yml: allowed-names requires in-game names of 1..32 letters/digits/underscores/dots/hyphens");
        if (!maintenance.isList("allowed-uuids")) warnings.add("modules/maintenance/config.yml: allowed-uuids must be a UUID list (use [])");
        if (maintenance.getList("allowed-uuids", List.of()).size() > 10000) warnings.add("modules/maintenance/config.yml: maximum10000 allowed UUIDs");
        for (Object raw : maintenance.getList("allowed-uuids", List.of())) {
            try { java.util.UUID id = java.util.UUID.fromString(Objects.toString(raw)); if (!id.toString().equals(raw)) throw new IllegalArgumentException(); }
            catch (IllegalArgumentException invalid) { warnings.add("modules/maintenance/config.yml: invalid/noncanonical UUID in allowed-uuids"); }
        }
        warnings.addAll(com.dravorax.essentialsdx.discord.DiscordSettings.validate(files.get("modules/discord/config.yml")));
        return warnings;
    }

    private static java.math.BigDecimal configuredAmount(final String raw) {
        if (raw == null || raw.length() > 128) throw new IllegalArgumentException("Invalid decimal length");
        final var value = new java.math.BigDecimal(raw);
        com.dravorax.essentialsdx.economy.MoneyAmounts.requireNonNegative(value);
        return value;
    }

    private static void validateVisualValues(final String file, final YamlConfiguration yaml,
                                             final List<String> errors) {
        for (final String key : yaml.getKeys(true)) {
            if (key.endsWith("-material") || key.endsWith(".material") || key.startsWith("status-materials.")) {
                final String name = yaml.getString(key, "");
                final var material = org.bukkit.Material.matchMaterial(name);
                if (material == null || !material.isItem() || material.isAir()) {
                    errors.add(file + " at " + key + ": expected a non-air inventory item material.");
                }
            }
        }
    }

    private static void validatePrices(final YamlConfiguration file, final String name, final boolean allowEmpty,
                                       final List<String> warnings) {
        final var prices = file.getConfigurationSection("prices");
        if (prices == null) {
            if (allowEmpty) warnings.add(name + " at prices: expected a material-to-price mapping (use {}).");
            else warnings.add(name + " has no prices; add sale prices here or in " + SellPricing.WORTH_FILE + ".");
            return;
        }
        if (!allowEmpty && prices.getKeys(false).isEmpty()) {
            warnings.add(name + " has no prices; add sale prices here or in " + SellPricing.WORTH_FILE + ".");
        }
        for (final String key : prices.getKeys(false)) {
            if (org.bukkit.Material.matchMaterial(key) == null) {
                warnings.add("Unknown material " + key + " in " + name + ".");
            }
            try {
                SellPricing.parsePrice(prices.getString(key));
            } catch (final IllegalArgumentException exception) {
                warnings.add(name + " at prices." + key
                        + ": expected a non-negative price with at most 30 integer and 8 decimal digits.");
            }
        }
    }

    private static void validateAnnouncements(final YamlConfiguration file, final List<String> warnings) {
        validateChoice(file, "defaults.mode", Set.of("CHAT", "TITLE", "ACTION_BAR"), warnings,
                "modules/announcements/content.yml");
        final org.bukkit.configuration.ConfigurationSection groups = file.getConfigurationSection("groups");
        if (groups == null || groups.getKeys(false).isEmpty()) {
            warnings.add("modules/announcements/content.yml has no announcement groups.");
            return;
        }
        for (final String group : groups.getKeys(false)) {
            for (String key : List.of("enabled", "random-order")) if (groups.isSet(group + '.' + key))
                validateBoolean(file, "groups." + group + '.' + key, warnings, "modules/announcements/content.yml");
            if (groups.isSet(group + ".interval-seconds")) validateRange(file,
                    "groups." + group + ".interval-seconds", 15, 86_400, warnings, "modules/announcements/content.yml");
            final org.bukkit.configuration.ConfigurationSection entries =
                    groups.getConfigurationSection(group + ".announcements");
            if (entries == null || entries.getKeys(false).isEmpty()) {
                warnings.add("Announcement group " + group + " has no announcements.");
                continue;
            }
            for (final String id : entries.getKeys(false)) {
                final String entryRoot = "groups." + group + ".announcements." + id + '.';
                if (entries.isSet(id + ".enabled")) validateBoolean(file, entryRoot + "enabled", warnings, "modules/announcements/content.yml");
                for (String time : List.of("fade-in", "stay", "fade-out")) if (entries.isSet(id + ".title-times." + time))
                    validateRange(file, entryRoot + "title-times." + time, 0, 1200, warnings, "modules/announcements/content.yml");
                if (entries.isSet(id + ".sound-volume")) validateDecimalRange(file, entryRoot + "sound-volume", 0, 2, warnings, "modules/announcements/content.yml");
                if (entries.isSet(id + ".sound-pitch")) validateDecimalRange(file, entryRoot + "sound-pitch", 0.5, 2, warnings, "modules/announcements/content.yml");
                final String mode = entries.getString(id + ".mode", file.getString("defaults.mode", "CHAT"))
                        .toUpperCase(java.util.Locale.ROOT);
                if (!Set.of("CHAT", "TITLE", "ACTION_BAR").contains(mode)) {
                    warnings.add("Announcement " + group + '.' + id
                            + " has invalid mode; expected CHAT, TITLE, or ACTION_BAR.");
                }
                if (mode.equals("CHAT") && entries.getStringList(id + ".lines").isEmpty()
                        && entries.getString(id + ".text", "").isBlank()) {
                    warnings.add("Chat announcement " + group + '.' + id + " has no lines or text.");
                }
                if (mode.equals("TITLE") && entries.getString(id + ".title", "").isBlank()) {
                    warnings.add("Title announcement " + group + '.' + id + " has no title.");
                }
            }
        }
    }

    private static void validatePunishments(final YamlConfiguration file, final List<String> warnings) {
        final org.bukkit.configuration.ConfigurationSection definitions =
                file.getConfigurationSection("punishments");
        if (definitions == null || definitions.getKeys(false).isEmpty()) {
            warnings.add("modules/moderation/config.yml has no punishment definitions.");
            return;
        }
        final Set<String> categories = Set.of("CHAT", "BAN", "BLACKLIST", "ADMIN");
        final Set<String> types = java.util.Arrays.stream(com.dravorax.essentialsdx.moderation.PunishmentType.values())
                .map(Enum::name).collect(java.util.stream.Collectors.toUnmodifiableSet());
        for (final String id : definitions.getKeys(false)) {
            final String root = "punishments." + id + '.';
            validateBoolean(file, root + "enabled", warnings, "modules/moderation/config.yml");
            validateChoice(file, root + "category", categories, warnings, "modules/moderation/config.yml");
            validateChoice(file, root + "type", types, warnings, "modules/moderation/config.yml");
            validateString(file, root + "reason", warnings, "modules/moderation/config.yml");
            final String duration = file.getString(root + "duration", "");
            if (DurationParser.parse(duration).isEmpty()) {
                warnings.add("Invalid punishment duration at " + root + "duration: " + duration + '.');
            }
            if (org.bukkit.Material.matchMaterial(file.getString(root + "material", "")) == null) {
                warnings.add("Unknown punishment material at " + root + "material.");
            }
        }
    }

    private static void validateModerationPolicy(final YamlConfiguration file, final List<String> errors) {
        final String name = "modules/moderation/policy.yml";
        validateRange(file, "escalation.lookback-days", 1, 36500, errors, name);
        validateRange(file, "evidence.minimum-length", 1, 1000, errors, name);
        final var roles = file.getConfigurationSection("roles");
        if (roles == null || roles.getKeys(false).isEmpty()) errors.add(name + ": roles cannot be empty.");
        else for (String role : roles.getKeys(false)) {
            final String path = "roles." + role + ".";
            validateRange(file, path + "power", 1, 100, errors, name);
            validateString(file, path + "permission", errors, name);
            validateBoolean(file, path + "allow-permanent", errors, name);
            try {
                com.dravorax.essentialsdx.moderation.PunishmentPolicy.maximumDuration(
                        file.getString(path + "maximum-duration", ""));
            } catch (IllegalArgumentException exception) {
                errors.add(name + ":" + path + "maximum-duration is invalid.");
            }
        }
        for (String type : file.getStringList("evidence.required-types")) {
            if ("IP_BAN".equals(type)) continue;
            try { com.dravorax.essentialsdx.moderation.PunishmentType.valueOf(type); }
            catch (IllegalArgumentException exception) { errors.add(name + ": unknown evidence type " + type); }
        }
        final var offences = file.getConfigurationSection("escalation.offences");
        if (offences != null) for (String id : offences.getKeys(false)) {
            long previous = -1;
            for (var stage : offences.getMapList(id + ".stages")) {
                try {
                    final long after = Long.parseLong(String.valueOf(stage.get("after")));
                    if (after < 0 || after <= previous) throw new IllegalArgumentException();
                    previous = after;
                    com.dravorax.essentialsdx.moderation.PunishmentType.valueOf(String.valueOf(stage.get("type")));
                    if (DurationParser.parse(String.valueOf(stage.get("duration"))).isEmpty())
                        throw new IllegalArgumentException();
                } catch (IllegalArgumentException exception) {
                    errors.add(name + ": escalation.offences." + id + ".stages has an invalid or unordered stage.");
                }
            }
        }
    }

    private static void validateBoolean(final YamlConfiguration file, final String path,
                                        final List<String> warnings, final String fileName) {
        if (!file.isBoolean(path)) {
            warnings.add("Invalid value in " + fileName + " at " + path + "; expected true or false.");
        }
    }

    private static void validateRange(final YamlConfiguration file, final String path, final int minimum,
                                      final int maximum, final List<String> warnings, final String fileName) {
        if (!file.isInt(path)) {
            warnings.add("Invalid value in " + fileName + " at " + path + "; expected an integer from "
                    + minimum + " to " + maximum + '.');
            return;
        }
        final int value = file.getInt(path);
        if (value < minimum || value > maximum) {
            warnings.add("Invalid value in " + fileName + " at " + path + ": " + value
                    + "; expected an integer from " + minimum + " to " + maximum + '.');
        }
    }

    private static void validateDecimalRange(final YamlConfiguration file, final String path,
                                             final double minimum, final double maximum,
                                             final List<String> warnings, final String fileName) {
        final Object raw = file.get(path);
        if (!(raw instanceof Number number) || !Double.isFinite(number.doubleValue())) {
            warnings.add("Invalid value in " + fileName + " at " + path + "; expected a number from "
                    + minimum + " to " + maximum + '.');
            return;
        }
        final double value = number.doubleValue();
        if (value < minimum || value > maximum) {
            warnings.add("Invalid value in " + fileName + " at " + path + ": " + value
                    + "; expected a number from " + minimum + " to " + maximum + '.');
        }
    }

    private static void validateString(final YamlConfiguration file, final String path,
                                       final List<String> warnings, final String fileName) {
        final String value = file.getString(path);
        if (value == null || value.isBlank()) {
            warnings.add("Invalid value in " + fileName + " at " + path + "; expected non-blank text.");
        }
    }

    private static void validateChoice(final YamlConfiguration file, final String path,
                                       final Set<String> choices, final List<String> warnings,
                                       final String fileName) {
        final String configured = file.getString(path);
        final String value = configured == null ? "" : configured.toUpperCase(java.util.Locale.ROOT);
        if (!choices.contains(value)) {
            warnings.add("Invalid value in " + fileName + " at " + path + "; expected one of " + choices + '.');
        }
    }

    private static void validateCommandSwitches(final YamlConfiguration file,
                                                final List<String> warnings, final String fileName) {
        final org.bukkit.configuration.ConfigurationSection commands = file.getConfigurationSection("commands");
        if (commands == null) {
            return;
        }
        for (final String command : commands.getKeys(false)) {
            validateBoolean(file, "commands." + command, warnings, fileName);
        }
    }
}
