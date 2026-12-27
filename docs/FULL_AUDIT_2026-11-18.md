# EssentialsDX 0.4.3-beta.3 audit

Completed November 18, 2026. The historical beta distribution included both
obfuscated JARs and their SHA-256 checksums.

## Findings fixed

| Finding | Fix | Verification |
| --- | --- | --- |
| Four discarded kit grants with 16 command rewards could consume all 64 reward slots while staff review showed an empty queue. | Held commands enter review with their parent grant. Discard resolves both in one transaction, preserves the staff decision, and never dispatches abandoned commands. Startup repairs records left behind by older releases. | Before-and-after SQLite probes and rollback, legacy migration and isolated-grant regressions. The exact obfuscated JARs also passed five review/discard cycles and recovered legacy rows. |
| If an owner or global scheduler rejected dispatch after a kit command was reserved, the reservation stayed hidden until restart. | Retirement submits the durable result for staff review. If shutdown prevents the write, startup quarantines the reservation. | Tests rejected both player and console dispatch after reservation and confirmed no replay. |
| An async message completing after quit could repopulate repeat and rate counters for a departed login or contaminate a reconnect. | Chat limits now belong to the exact login session. Quit detaches those counters before another login can use them. | Controlled quit/reconnect interleavings and native chat limits, reconnects and AFK clearing. |
| Async chat could write AFK activity after quit cleanup. Bukkit could also run queued callbacks against an old player object when the same UUID reconnected. | Chat activity runs on the player scheduler. The Bukkit scheduler checks the exact current player object before running a callback. Folia uses native entity retirement. | Source regressions and a native same-UUID disconnect/reconnect test of the packaged scheduler on all four platforms. |
| An incremental regional build could package an older `plugin.yml` version. | Gradle tracks the version when expanding the regional descriptor, and the archive verifier asserts the embedded version. | The corrected regional archive differs from the earlier candidate only in `plugin.yml`. |

## Verification of the final artifacts

| Check | Result |
| --- | --- |
| Gradle | 1,513 tests across 158 suites. Zero failures, errors or skips. Real PostgreSQL integration and crash subprocess tests ran. JaCoCo measured 68.74% line and 55.23% branch coverage. |
| Folia, Paper, Purpur and Spigot 1.21.11 | 93 native feature checks with LuckPerms. Verified item sales and exact balance credit, homes and warps, menu opening, moderation history, kit metadata and overflow delivery, XP upgrades, chat limits, AFK clearing and stale callback retirement. Folia also passed Overworld, Nether and End RTP with the five-second countdown and admin module toggles. |
| Paper 26.2 build 135 and Folia 26.2 build 7 | 12 console checks on Java 25. Both servers enabled the plugin with SQLite, ran the three time commands, applied a reviewed reload and stopped cleanly. |
| Regional preview | 51 native checks and eight saved-data checks with two Folia 1.21.11 workers, Velocity, PostgreSQL, Redis and LuckPerms. Covered cross-worker homes, warps, RTP and spawn, plus saved inventory and transfer receipts. The fixture used MultiRegionDX 1.0.5-beta.5 and the pinned boundary hotfix. |
| SQLite | 48 databases passed integrity and foreign-key checks after the standalone fixtures stopped. |
| Archive and source review | Both archives match 412 hashed build inputs. Verified descriptors, 357 plugin classes, 308 renamed internals, bundled resources and notices, and absence of fixture code, source files and the obfuscation mapping. The source review and selected bytecode checks found no backdoor. |

## Folia memory investigation

The beta.2 baseline completed 24 waves with 7,680 confirmed commands, 504 menu
opens and 96 home teleports. Four accounts used homes in separate regions, and
24 additional accounts joined and quit. Active teleports, retained chunks,
pending TPA requests and queued async work returned to zero after every wave.

The beta.3 workload enabled chat protection and added unprivileged public chat.
Two attempts each found one disconnected player still reachable at an idle GC
sample. The diagnostic attempt kept that player through another 105 seconds of
idle checks. The heap path was `DedicatedPlayerList.playersByName` → `HashMap`
entry → `ServerPlayer`. The tracked EssentialsDX chat sessions, scheduled work,
teleport operations, RTP searches and chunk leases were absent after quit.

The same Folia 1.21.11 build 14 (`529aabc`) reproduced a retained player with an empty
plugins folder on wave 16, after 96 cross-region disconnects in batches of six.
One `ServerPlayer` remained after 10 seconds of idle and at a second sample
15 seconds later. The control heap showed the same strong reference from
`DedicatedPlayerList.playersByName` while the server listed zero online players.
Folia has an open proposal to replace the name index with a concurrent map.
[Folia pull request #497](https://github.com/PaperMC/Folia/pull/497)

The evidence establishes where the sampled player was retained. Long-duration
memory behavior and capacity on production workloads remain unmeasured.

The suite covers the paths listed above. Full player and GUI behavior across
every requested release, rendered menus and sounds, external economy providers,
and MultiRegionDX 2.0 compatibility remain unverified. The
[release checklist](RELEASE_GATES.md) records the wider acceptance scope.
