# EssentialsDX audit — 8 September 2026

Historical artifact report. The [0.3.4 correction/verification report](DEVELOPMENT_VERIFICATION_2026-10-19_AUDIT_CORRECTIONS.md)
records fixes and exact new evidence for the seven original findings plus the
additional enchantment API defect. The [0.3.3 feature-wide audit](FULL_AUDIT_2026-10-19.md)
and older results below remain historical, not fresh passes of the current artifact.

## 1. Overall result

This is a repair and verification pass over the existing plugin, not a new feature release. The review covered the original 100 production Java files, configuration resources, service callers and tests before implementation; two small internal helpers bring production Java to 102 files. The command surface remains 103 canonical labels, 17 aliases, 21 modules, 44 YAML resources and 153 declared permissions.

The build is still development software. Important money-integrity, cancellation, permission, persistence and compatibility defects were repaired. Neither a source review nor passing tests establish zero bugs, zero backdoors in dependencies, full Folia feature parity, or support for every requested Minecraft version.

**Final automated build: 170 tests passed, zero failures/errors/skips, including real PostgreSQL.** The shaded/source/Javadoc JAR tasks and coverage report completed on Java 21, with all tasks rerun and the build cache disabled. Artifact SHA-256: `824862e1a22ebc0bed12ba58c52614d5d7dcf8944113d9b37b2f2fa7a749bc24`. September 4 results remain historical in [ENGINEERING_REPORT.md](ENGINEERING_REPORT.md) and [LOAD_TESTING.md](LOAD_TESTING.md); they are not silently attributed to this artifact.

## 2. Critical/high-impact issues fixed

| Problem and location | Why it mattered | Repair |
|---|---|---|
| Self-transfer in `EconomyRepository` | A direct repository call could overwrite the same account twice and create money | Reject self-transfer at the storage boundary, independently of command checks |
| Unbounded decimal exponents in economy inputs/configuration | Very short input could trigger enormous decimal expansion/allocation | `MoneyAmounts` bounds precision/scale/integer digits before scaling or rendering; commands also bound input length |
| Queued teleport cancellation/replacement in `TeleportOperation`, `TeleportCoordinator`, `DefaultRtpService` | A stale callback could move a cancelled player or take ownership of a newer operation | Monotonic terminal states, operation identity checks, one search per player, final live authorization/destination guards |
| Shutdown-rejected work in scheduler, sales and repositories | Futures/busy gates could remain unresolved; sale outcomes could be handled unsafely | Exactly-once rejection callbacks settle pending work, release admission state and preserve uncertain durable sale records |
| Vault identity overloads | Null or changed names could address the wrong logical account | Preserve the supplied OfflinePlayer UUID in account operations; reject non-finite amounts |
| Reviewed TPA identity | A GUI selection could resolve a replacement request with different direction | Atomic resolution of the exact immutable reviewed request, recipient and expiry |
| Persistence dirty-state and setup races | Concurrent writes or an old setup draft could lose a later destination update | Mark dirty under the mutation lock; compare-and-set reviewed spawn pairs and migration inserts |

## 3. Other bugs fixed

- Spigot's runtime loom builder is a standard builder despite its API's more-specific generic declaration. Selecting a broadly typed menu before calling `builder()` avoids compiler-generated invalid casts; location-only settings are applied only to compatible builders.
- Old `CHAIN` menu materials are normalized to `IRON_CHAIN`, and the bundled help icon uses the current name. Strict item validation otherwise correctly rejected the old default at startup.
- Home/warp no-name commands now honor the configured menu choice even when only one destination exists.
- GUI navigation/control slots stay distinct when layouts shrink or overlap. Empty RTP content cannot overwrite Close. Cross-file validation rejects more enabled RTP profiles than the menu can hold, preserving the previous configuration.
- Pending TPA lists paginate beyond the first page. Selector callbacks retain UUID/name snapshots rather than the entire online-player list.
- RTP confirmation switches, clear-confirmation timing, staff-spy formatting and setup header text are now used by their consumers.
- `/rules` belongs to the player module. Join-spawn placement rechecks its module before delayed execution. Help/history and menu callbacks respect current enable/permission state.
- AFK marking rechecks recent activity atomically; offline state is removed and vanished AFK announcements are not disclosed.
- Safe enchantment changes reject conflicts. Seen/private-message flows do not reveal hidden players through their success paths.

## 4. Security fixes

Queued actions recheck authorization after asynchronous lookups, at GUI transitions and before native movement. Staff-chat toggles no longer preserve access after permissions or modules change. Existing separate `.others` and punishment-role/action policies remain in force.

Command spam classification now canonicalizes namespaced/case/whitespace forms; message aliases share their semantic rate window. TPA rate enforcement is inside the service, covering both commands and GUI requests. Staff spy/audit output redacts authentication arguments, including nested sudo forms, and strips control characters. This cannot control separate logging performed by the server or other plugins.

Message substitution keeps player-controlled text out of MiniMessage action parsing. Trusted click templates interpolate arguments once without recursively parsing supplied markup. Malformed YAML diagnostics retain the exact file and parser position while removing snippets that could expose secrets. Empty branding/message values remain intentional rather than being replaced unexpectedly.

Non-operators receive no EssentialsDX command permissions by default. Tests check canonical, alias and namespaced forms, module gating and deferred revocation. This does not restrict vanilla or third-party commands with their own permissions.

## 5. Backdoor audit

No hidden operator grants, shell/process execution, remote code downloads or undisclosed HTTP/socket clients were found in the reviewed EssentialsDX source. Relevant searches were followed to their callers: Runtime is used for JVM-memory reporting; reflection is used for known platform/integration compatibility; plugin messaging is the configured proxy Connect workflow. Administrative command execution remains an explicit permissioned feature, not a hidden channel.

The shaded package is checked for duplicate entries, preserved licenses, relocated libraries and accidental bundling of server/optional-provider APIs. This is not a full independent audit of SQLite native binaries, JDBC dependencies, the server implementation or every external plugin. No third-party security certification is claimed.

## 6. Performance audit

| Before/problem | After | Expected impact and evidence boundary |
|---|---|---|
| Moderation movement checks scanned all players' punishment history | Per-player index, maintained with the authoritative map; rotation-only movement exits early | Hot-path work scales with the target's history rather than global history; no invented speedup percentage |
| Offline name lookup could block an entity/main thread | Bounded asynchronous lookup: 32 active and one pending per sender per lookup service, then owning-thread revalidation | Three command-family instances can admit up to 96 lookups combined; removes that lookup wait from tick execution, not provider latency |
| Repeated RTP requests started redundant searches | Coalesced per-player preparation with bounded attempts and cancellation | Avoids duplicate chunk work; no independent elapsed-time search deadline |
| Sell-menu clicks could queue repeated refreshes | One pending refresh per menu | Less redundant inventory reconstruction under rapid clicks |
| Configuration revision access could contend with reload I/O | Published volatile revision and atomic effective snapshot | Ordinary readers do not wait for disk parsing |
| Historic cooldown/player/request state could outlive useful work | Opportunistic expiry and lifecycle cleanup | Reduced retention; not a measured long-duration leak guarantee |

Diagnostics distinguish queued/failed saves, SQL operation latency and end-to-end teleport time. Heap is explicitly **whole-server JVM heap**, never an EssentialsDX-only memory claim. Spigot still has synchronous chunk-loading fallback; classic Vault calls and native player-save checkpoints have synchronous boundaries. High concurrency can still queue SQL work behind the bounded connection pool. Production-sized throughput and memory-retention testing remain release gates.

## 7. Memory audit

RTP/teleport operations, rejected asynchronous work and offline lookups now settle and release their admission state. GUI selectors avoid retaining the whole Player collection. Shutdown clears owned operations, cancels tasks, closes executors/pools and deregisters owned JDBC drivers. Cleanup failures are isolated so one failure does not skip every later resource.

Persistent profiles, homes and punishment history are intentionally cached in memory. The moderation index adds references to improve hot reads; it does not provide history retention or eliminate growing dataset cost. Large histories and long reconnect/idle cycles still require profiling. No plugin-only retained-heap measurement or zero-leak assertion is made.

## 8. Concurrency audit

World/block checks execute on the destination region; inventory, presentation and movement operations are scheduled to their owning entity/main thread. Configuration/setup workers request permission checks on that thread instead of reading Bukkit permissions themselves. Database and file workers remain separate from world access. This is not a claim that every permission-provider read has been verified on every platform: cross-player utility callbacks still recheck the sender's permissions from the target's entity context. The provider/thread-safety contract for that access remains a specific verification boundary. No crash was demonstrated by that read, but it prevents an unconditional ownership-certification claim. Folia's [official threading rules](https://github.com/PaperMC/Folia#the-new-rules) require evaluating the actual data and provider contract, not assuming all APIs become thread-safe.

Deterministic tests control queued chunk, region, entity and shutdown callbacks. They exercise cancellation, replacement ownership, permission/configuration changes, retirement, duplicate requests, replay and concurrent request consumption. These checks are stronger than a sequential happy-path test but do not prove every native scheduling interleaving.

Cancellation cannot reverse a native teleport or external handoff already in progress. Completion continuations have no guaranteed Bukkit context; third-party API implementations must provide their own equivalent guarded/reviewed semantics. See [API.md](API.md) and [FOLIA.md](FOLIA.md).

## 9. Database / Redis audit

SQLite and PostgreSQL cover built-in balances, transactions and SQL sale recovery. Exact decimal constraints are enforced consistently; replay IDs cannot be reused for different transaction payloads. Pending-sale lookup has a state/date index and deterministic ordering. Repository imports cannot overwrite a concurrent destination creation.

Sale tests cover disconnects, rapid clicks, permission/pricing changes, rejected workers, failed native checkpoints and shutdown after debit. Ambiguous outcomes retain recovery information instead of issuing speculative refunds or repeating credits. An external Vault refund failure is audited; an external provider is not made transactionally atomic by this wrapper.

Local YAML remains the backend for other data. Invalid location/profile/account metadata fails closed without overwriting the original file. Atomic previous snapshots and final flushes reduce loss but cannot make independent files, Minecraft player data and SQL one crash-atomic transaction. Dirty writes survive a rejected/failed worker for a later mutation or shutdown retry; permanent disk failure is still an operator incident.

Redis, shared SQL homes/moderation/profiles, distributed session ownership and packet-level adapters are **not implemented**. They are not advertised as working integrations. See [STORAGE_RECOVERY.md](STORAGE_RECOVERY.md).

## 10. Existing features verified

Verification is separated into source review, deterministic tests and live runtime checks. The tests cover command registration/default permissions, item/workstation routing, money conservation/replay, sale recovery, configuration rollback/backups, messages, GUI slot allocation, migration, profile/location persistence, moderation policy/indexes, staff privacy, AFK, scheduler lifecycle, cooldowns, teleport/TPA/RTP races and region-provider selection.

Current runtime observations and final test totals are recorded in the concluding verification addendum below. Minecraft protocol packets can verify a menu opened, its slots, labels and colors; they are not rendered-client screenshots or audible sound evaluation. No blanket claim that all 103 commands were exercised on every platform is made.

## 11. Files modified

Production changes compared with the September 4 sources JAR are listed below. Prefix Java paths with `src/main/java/com/dravorax/essentialsdx/`:

```text
EssentialsDxPlugin.java
afk/AfkManager.java
api/service/TeleportService.java
api/service/TpaService.java
command/CommandInstaller.java
command/DestinationCommands.java
command/EconomyCommands.java
command/ItemCommands.java
command/MessagingCommands.java
command/ModerationCommands.java
command/OfflinePlayerLookup.java (new)
command/PlayerCommands.java
command/StaffCommands.java
command/TpaCommands.java
command/UtilityCommands.java
command/WorkstationCommands.java
config/ConfigurationManager.java
economy/BuiltInEconomyService.java
economy/EconomyRepository.java
economy/MoneyAmounts.java (new)
economy/SqlEconomyLedger.java
economy/SqlEconomyService.java
economy/SqlSaleCoordinator.java
integration/vault/EssentialsDxVaultProvider.java
integration/vault/VaultBackedEconomyService.java
integration/vault/VaultBridge.java
listener/AntiAbuseListener.java
listener/ModerationListener.java
listener/PlayerLifecycleListener.java
listener/StaffListener.java
menu/AdminMenuController.java
menu/HelpMenuController.java
menu/HistoryMenuController.java
menu/MenuController.java
menu/MenuSlots.java
menu/MenuTransitions.java
menu/PunishMenuController.java
menu/SellMenuController.java
menu/SetupMenuController.java
menu/WelcomeMenuController.java
messaging/MessageService.java
migration/EssentialsXDataReader.java
migration/EssentialsXMigrationService.java
moderation/ModerationRepository.java
module/ModuleManager.java
platform/PlatformScheduler.java
rtp/DefaultRtpService.java
setup/PermissionTemplates.java
storage/LocationRepository.java
teleport/CooldownService.java
teleport/TeleportCoordinator.java
teleport/TeleportOperation.java
tpa/DefaultTpaService.java
user/PlayerProfileRepository.java
user/UserStateService.java
```

Resources: `src/main/resources/messages.yml`, `modules/player/help-menu.yml` and `modules/rtp/worlds.yml` beneath the same resources root.

Test files added/edited in this pass, relative to `src/test/java/com/dravorax/essentialsdx/`:

```text
afk/AfkManagerTest.java
command/EconomyCommandsTest.java
command/OfflinePlayerLookupTest.java
command/WorkstationCommandsTest.java
config/ConfigurationManagerTest.java
economy/MoneyAmountsTest.java
economy/SqlSaleCoordinatorTest.java
integration/vault/EssentialsDxVaultProviderTest.java
integration/vault/VaultBackedEconomyServiceTest.java
listener/AntiAbuseListenerTest.java
listener/StaffListenerTest.java
menu/MenuSlotsTest.java
messaging/MessageServiceTest.java
migration/EssentialsXMigrationServiceTest.java
moderation/ModerationRepositoryTest.java
platform/PlatformSchedulerTest.java
rtp/DefaultRtpServiceTest.java
storage/LocationRepositoryTest.java
teleport/CooldownServiceTest.java
teleport/TeleportCoordinatorTest.java
teleport/TeleportOperationTest.java
tpa/DefaultTpaServiceTest.java
user/PlayerProfileRepositoryTest.java
```

Build/documentation: `build.gradle.kts`, `README.md`, `docs/API.md`, `docs/FOLIA.md`, `docs/HARDENING_PROGRESS.md`, `docs/ENGINEERING_REPORT.md`, `docs/LOAD_TESTING.md`, and this report. Distribution files are the shaded/source/Javadoc JARs and checksum manifest. Local test worlds, configurations, protocol logs and toolchains under ignored `.runtime-tests/`/`.toolchains/` are not product changes. No real Git repository exists here; the production inventory uses normalized source-JAR comparison, while the test inventory uses the recorded work and filesystem timestamps rather than pretending to be an exact Git diff.

## 12. Remaining concerns / release gates

1. Full Folia parity is not achieved: `/near`, cross-player inventory/ender-chest access and spectator attachment retain explicit ownership-safety restrictions.
2. Every intermediate version, Minecraft 26.3, every external economy provider, and standalone CraftBukkit are not certified. A Spigot runtime is evidence for Spigot, not automatically every fork.
3. Production-scale sustained load, network partitions, all power-loss points, long-term retained heap, and large punishment/profile datasets remain unverified. A four-client soak cannot establish thousands-player capacity.
4. YAML metadata and multi-file setup/configuration are not distributed/crash-atomic. Unknown SQL sales require manual reconciliation; there is no durable item-return mailbox. Read recovery guidance before production use.
5. Cloud-sync/antivirus filesystem interference can reject atomic replacements. One current Folia fixture experienced a logged access-denied write; later persistence recovered the home and warp. Do not interpret memory acceptance as durable disk success, or run production storage inside this development OneDrive fixture.
6. RTP bounds attempts, not elapsed chunk-load time. TPA recipient/expiry operations still scan active requests. Owner-defined help categories/entries remain finite layouts, not an unlimited paginated guide.
7. Rendered Minecraft visual/audio QA, every unusual item/recipe, fully externalized wizard/recovery prose, absent integration adapters and packet-level protection remain outstanding. Existing small caps/brand colors and conventional dynamic text are preserved.
8. Cross-player utility permission-provider access from the target context needs explicit thread-safety verification or further ownership isolation. The fresh multiplayer soak exercises self-heal and payments, not this other-player permission boundary.

## 13. Scores

Subjective engineering assessment of this **development build**, not measured availability, compliance, or security certification. Known limitations prevent a justified 9.5–10 rating.

| Area | /10 | Main reason it is not higher |
|---|---:|---|
| Feature correctness | 8.5 | Broader native recipe/command and platform matrix needed |
| Stability | 8.5 | Longer runtime/fault testing needed |
| Error handling | 8.8 | Cross-system crash ambiguity still requires operators |
| Main-thread performance | 8.2 | Native checkpoint, classic Vault and Spigot chunk boundaries |
| CPU efficiency | 8.4 | Improved hot paths; production load not measured |
| Memory efficiency | 8.1 | Whole YAML histories cached; no long-duration retained-heap proof |
| Database safety | 8.6 | Transaction/replay tests strong; inventory is a separate persistence domain |
| Concurrency | 8.7 | Queued-race regressions covered; native/platform interleavings remain |
| Security | 8.7 | Stronger authorization/input handling; no external penetration test |
| Backdoor safety | 9.0 | No suspicious reviewed source paths found; dependencies are a separate trust boundary |
| Configuration | 8.8 | Reviewed snapshots and validation; disk changes are not multi-file atomic |
| Messages / presentation | 8.5 | Small caps, brand palette and stable controls; rendered/audio review missing |
| Code quality | 8.6 | Clearer invariants/helpers; some large controller classes remain |
| Scalability | 7.8 | Local metadata caches, absent network adapters and small load fixture |
| Cleanup | 8.8 | Rejection/shutdown cleanup tested; extended leak testing still needed |
| **Overall** | **8.5** | **A stronger development build, not yet a fully certified network core** |

### Concluding verification addendum

The final Java 21 build ran all tasks with `--rerun-tasks --no-build-cache`: **170 tests passed, zero failures/errors/skips**, including PostgreSQL. JaCoCo reports 2,699/8,203 executable lines (**32.9%**) and 1,194/4,444 branches (**26.9%**) exercised by the automated suite. This deliberately exposes the gap between a full source review and full automated execution coverage. Native runtime tests below are separate and are not included in these coverage percentages.

The shaded artifact has 2,426 entries, zero duplicate names, 44 YAML resources, retained licenses/notices, relocated Kyori/Hikari, and no bundled Bukkit/Paper/Spigot/LuckPerms/Vault/PlaceholderAPI classes. Every source/test file in the isolated build snapshot matched the authoritative workspace by SHA-256. Bytecode inspection confirmed the loom fix contains no hidden location-builder casts. The final forced rebuild reproduced the same shaded JAR checksum recorded above.

| Check | Observation |
|---|---|
| Spigot 1.21.11, 4598-Spigot-56165ca-d74c5d8; Java 21.0.12.1 | Final JAR enabled; doctor/debug ran; all six authorized workstation screens opened, including repaired loom; clean disable/world save. Earlier audit candidate denied all six to a non-op and exercised home/warp GUI teleports and help. |
| Purpur 1.21.11 build 2568; Java 21.0.12.1 | Final JAR enabled; doctor ran; all six authorized workstation screens opened; clean disable/world save. Earlier audit candidate denied all six to a non-op. |
| Paper 1.21.11 build 132; Java 21.0.12.1, LuckPerms 5.5.81, VaultUnlocked 2.20.2, PlaceholderAPI 2.12.3 | Final JAR enabled with SQL economy; doctor/debug ran; SQL pool closed and world save completed at shutdown. This is startup/integration/diagnostic smoke, not a rerun of every September 4 gameplay test. |
| Folia 1.21.11 build 14; Java 21.0.12.1, LuckPerms 5.5.81, VaultUnlocked 2.20.2, SQLite | Final JAR enabled with two region workers. Fresh four-client run completed 592 commands with matching replies and no early disconnects/errors; both workers appeared in command logs; scheduler halt, SQL close and world/player save completed cleanly. September 7 candidate additionally passed six workstation deny/allow checks, home GUI teleport, world-selection/confirmation RTP and clean SQL shutdown. |
| Real PostgreSQL 17.11 | Two independent pools and 200 concurrent attempted transfers conserved money (100 successes); replay credited once and exact balances survived reopen. September 7 custom-format backup restored into separate `edx_restore_audit_20260907`: 201 transaction rows and balances 100 / 12.12345678. September 8 integration rerun also passed. |

These are loopback-only development fixtures, not production servers. DXAudit was temporarily an operator for authorized GUI checks; load clients use individual LuckPerms grants. Expected offline-mode/example-salt warnings remain. The September 7 Folia location access-denied error is explicitly retained in section 12; later saved YAML contained both the home and warp. GUI checks observe native menu packets and metadata, not a rendered/audible client review.

The September 8 Folia functional soak lasted 300.867 seconds, 148 rounds: 200 balance queries, 196 payments and 196 self-heals. It received 200 balance replies, 196 payer replies, 196 recipient replies and 196 heal replies; the analyzer passed with no unexpected messages. Individual post-run console queries confirmed 100 / 100 / 100 / 100 balances, total 400. An initial batch of offline-name balance lookups hit the per-sender admission guard, so those checks were repeated sequentially. Initial X positions were -8.5 / 2000.5 / 4000.5 / 6000.5. Raw local evidence: `tools/acceptance/soak-25580-1788847823358.jsonl`; reproduce using the existing [load harness](LOAD_TESTING.md). This is an additional functional run, not a capacity benchmark or a new spark/JFR profile.

Post-run session diagnostics (not isolated to the timed workload): 403 SQL operations, average 12.71ms, maximum 510.87ms, eight above 100ms, zero failures/queued writes; six profile saves averaged 162.65ms, maximum 460.68ms, four above 100ms, zero failures. Whole-JVM heap was 397 MB. These outliers are retained: the laptop also ran build/server startup work, and the run must not be advertised as uniformly low-latency performance.
