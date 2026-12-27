# EssentialsDX 0.4.3-beta.2 audit

November 14–15, 2026

## Findings and fixes

| Severity | Finding | Fix |
| --- | --- | --- |
| High | On beta.1, a player with `/sudo` and `/balance` could make an operator run `/eco give` and credit their own account. I reproduced a $1,000 credit with an ordinary LuckPerms account on Paper. | `/sudo` requires an owner-reviewed, namespaced command label. The default allows only `essentialsdx:ping`. Set `allowed-sudo-commands: []` in `modules/staff/config.yml` to block every dispatch. The existing critical blocks still apply. Every additional command runs with the target's authority, including any arguments the caller supplies. |
| Medium | Command spy could expose private-message text to staff without social-spy permission. Queued command-spy and social-spy callbacks could also deliver after the viewer turned the feature off. | EssentialsDX redacts private-message arguments in its command-spy and command-audit output. Both spy paths recheck the viewer's toggle and permission when delivering. Minecraft and other plugins control their own logs. |
| Medium | A message callback from a previous login could repopulate `/reply` after disconnect. A rejected delivery could clear unrelated session state for the recipient. | Private messages identify both login sessions. Quit and reply-target updates use the same lock. A rejected delivery leaves unrelated toggles alone. |
| Medium | A disconnected player's in-flight native teleport could retain an active operation. A submitted regional transfer could retain its local admission slot while awaiting the external result. | Disconnect retires both local operations. A late regional result can still settle a fenced durable receipt. A late native completion cannot restore the retired standalone operation. |
| Medium | Purpur interrupted a profile writer inside `FileChannel.force` during an orderly stop. Scheduler retirement could also reject queued profile edits before the profile repository's final flush. | Plugin shutdown flushes accepted profile edits before retiring their scheduler, rejects unstarted scheduler work, and gives running workers time to finish. |
| Medium | Windows denied atomic replacement of `profiles.yml` twice in one Folia run. A transient file lock could reject the save and its shutdown retry. | YAML snapshots and journaled configuration writes retry the same atomic replacement for up to five bounded backoffs on access denial. Persistent denial still fails with the original error. |
| Low | God-mode toggles and empty ignore sets could accumulate after disconnects or ignore/unignore cycles. | Quit clears the session-only god toggle. Removing the last ignored player removes the empty set. |
| Dependency | The bundled pgJDBC release preceded fixes for CVE-2026-107314 and CVE-2026-107315. SQLite JDBC also had a newer native release. | Updated and checked the bundled pgJDBC 42.7.14 and SQLite JDBC 3.54.1.0 in both variants. [pgJDBC security advisories](https://jdbc.postgresql.org/security/) · [SQLite JDBC release](https://github.com/xerial/sqlite-jdbc/releases/tag/3.54.1.0) |

## Security review

The review followed command routing and permissions, deferred callbacks, proxy
messages, outbound webhooks, SQL configuration and shutdown paths. It also
inspected selected sensitive method references across all 356 EssentialsDX
classes in the obfuscated standalone JAR. The review found the `/sudo` privilege
escalation above and found no hidden operator grant, process launcher or
remote-command listener in the inspected code. Dispatch references led to
`/sudo` and owner-configured kit rewards. Outbound references led to configured
proxy transfers and Discord notifications. SQL password references read
configured environment variables. The selected dependency scan missed the
pgJDBC advisories for beta.1, so the dependency decision used vendor advisories.

## Verification

The released obfuscated JARs match the verified fixture artifacts by SHA-256.
The standalone runs passed 310 recorded checks across 15 disposable server runs.
After shutdown, 90 SQLite databases passed integrity and foreign-key checks.
The historical beta distribution included both obfuscated JARs and their
checksums.

| Check | Result |
| --- | --- |
| Full Gradle suite | 1,501 tests across 158 suites. Zero failures, errors or skips. Real PostgreSQL integration tests and process-interruption probes ran. JaCoCo reported 68.44% line coverage and 55.04% branch coverage. |
| Paper 1.21.11 with LuckPerms | Rejected 137 namespaced command labels and aliases for an ordinary player. Replayed the beta.1 `/sudo` exploit and confirmed the balance stayed at $0. Approved `ping` dispatch, private-message redaction, `/ignore`, and time/menu/configuration smoke checks passed. |
| Folia 1.21.11 with LuckPerms | Verified four-item sale and exact $400 credit, homes and warps, workstations, setup and admin screens, moderation history, and cases. Kits passed inventory, armor and offhand capture, metadata round-trip, cooldown editing, auto-equip, full-inventory overflow recovery and XP upgrade. |
| Folia 1.21.11 RTP and admin GUI | Toggled the countdown module off and on through the confirmation GUI. Teleported to the Overworld, Nether and End with title packets counting 5 through 1. Each client stayed connected for at least 10 seconds after landing. |
| Purpur and Spigot 1.21.11 with LuckPerms | Each passed 25 native time, permission, reload and menu smoke checks. |
| Book and freeze regressions on 1.21.11 | 11 native checks passed on each of the four platforms. Book conversion preserved custom metadata. Freeze blocked EssentialsDX spawn until durably revoked, including after a disable/re-enable of moderation. |
| Folia 1.21.11 with PlaceholderAPI 2.12.3 | Passed 14 checks across enabled and disabled modes. Cross-region nickname expansion ran on the target owner, respected the configured colour policy, and was blocked when disabled. |
| Paper 26.2 build 135 and Folia 26.2 build 7 on Java 25 | Each loaded with SQLite, ran all three console time commands, and completed a reviewed runtime configuration reload and shutdown. |
| Regional preview | Two Folia 1.21.11 workers, Velocity, real PostgreSQL, Redis and LuckPerms passed 51 cross-worker checks and eight stopped-data checks for homes, warps and inventories. Both workers ran the same release JAR. The fixture used MultiRegionDX 1.0.5-beta.5 and its checksum-verified boundary hotfix. |
| Windows file lock | A real Windows file handle blocked the initial atomic replacement. The replacement in the exact standalone JAR retried, waited for the sharing lock to release, and committed the new content intact. |
| Packaging | Both packaging verifiers passed. ProGuard renamed 307 internal classes. Independent checks verified 412 frozen inputs, both archive hashes and CRCs, descriptor variants, the bundled JDBC versions, and absence of source, mapping, and test fixture classes. |

The headless client used for 1.21.11 lacked a 26.2 protocol schema. Console
commands on the 26.2 servers exercised native plugin enablement and configuration.
Rendered menus, sound quality, complete positive and negative input combinations
for every command, every supported point release, external economy providers and
production-scale or multi-day load remain outside the measured scope.

Earlier native attempts exposed test timing assumptions. The permission sweep
hit Paper's native spam limiter before the fixture added a namespace-specific
exemption. A Purpur moderation pass observed an unrefreshed command tree after a
LuckPerms grant. The successful repeat reconnected and proved the granted
`/spawn` action before freezing the player. The kit test now waits for durable
save and delivery messages before inspecting the inventory. The Windows
filesystem errors were independently reproduced and fixed in the product.

## Memory and shutdown

A Folia 1.21.11 run used the exact standalone candidate with LuckPerms and
SQLite. Four repeat load cycles made 1,280 confirmed balance, heal, payment and
private-message requests, opened 80 menus and completed 16 home teleports.
Four additional player identities joined, opened a menu and disconnected.
The workload restored the four repeat players' balances to $100 each.
JFR covered 208 seconds and recorded 24 collections.

| Post-disconnect live heap sample | Whole server JVM | EssentialsDX-owned shallow bytes |
| --- | ---: | ---: |
| 1 | 335.91 MiB | 34,376 |
| 2 | 263.15 MiB | 34,456 |
| 3 | 263.39 MiB | 34,504 |
| 4 | 263.59 MiB | 34,552 |

Each sample contained zero concrete Minecraft player instances, tracked
teleport operations, RTP search objects, chunk leases and queued scheduler
tasks. The plugin reported zero async tasks, active teleports, retained
teleport chunks and pending TPA requests after each cycle. It kept the same
two named service threads throughout the samples and logged a completed
economy-pool shutdown. The shallow-byte figures exclude bundled dependencies.
New player identities populate persistent profiles. This run checks retention
after short, repeated sessions. Multi-day churn, reload/unload of other
plugins, and network-scale memory behavior remain unmeasured.
