# EssentialsDX 0.3.1 — audit fixes and kits

October 16, 2026. Scoped development verification, not universal production certification.

## Exact artifact

- Public filename: `EssentialsDX-0.3.1.jar`; plugin metadata `0.3.1-SNAPSHOT`.
- Size: **15,795,151 bytes**.
- SHA-256: `b5de7f74735f2cd5308c5886d033ee04a2755cb1ddf7ca1a35a9a9b78ae0339d`.
- Java 21; **266 renamed implementation classes**. Packaging verification checks
  stable entry points, original resources/notices, no duplicate entries and no
  packaged sources/mapping. Obfuscation discourages inspection; it cannot make
  JVM code impossible to reverse engineer.
- Independent public-API consumer compilation against this exact obfuscated JAR
  and Spigot API passed, without normal source/classes on its classpath.
- The preceding public 0.3.0 artifact and its original evidence are unchanged.

## Corrected findings

| Finding | Correction and verification |
| --- | --- |
| F1: stale live inventory authority | Guard every native click/drag, including bottom-inventory shortcuts; current base/`.others`, module/command and target validity must pass. An idle sweep closes revoked views. Native tests retain the target's three diamonds in both inventory and ender chest after de-op. Cross-player Folia native views remain deliberately unavailable. |
| F2: queued give/private whois | Bounded actor-owner reauthorization and revision/module checks precede mutation/snapshot. Private replies recheck access. Regression tests revoke access between scheduling, target snapshot and delivery. |
| F3: vanished reconnect announcement | Join and quit both honor canonical vanish state and the owner's presence switch. Native observer receives no returning join announcement; native tab hiding remains active. |
| F4: disabled Vanish sessions | Owner-thread retirement and viewer-thread reveals retain interaction protection until successful completion. Rejected reveals retry; stale callbacks cannot reveal a reactivated player. Native admin-GUI disable/reload restores visibility. |
| F5: deleted nested defaults | Removed help-category entries and grouped announcements stay removed across validated saves, restart and reviewed appearance presets. |
| F6: missing compact admin cards | Valid 27-slot menus paginate: 23 module cards then four. Native navigation reaches all 27, including Maintenance and IP Restrictions. |
| F7: disabled nickname restoration | Disabled module prevents saved-name restoration and deferred visual application. It does not blindly reset another plugin's display names. |
| F8: native visibility in list | Player viewers' `canSee` restriction is respected in addition to EssentialsDX vanish policy. Regression test covers another plugin's native-hidden result; no specific external vanish integration is certified. |

The old diagnostic tests demonstrated bugs by asserting unwanted behavior.
This run uses corrected regression assertions; passing historical diagnostic
tests is not presented as evidence of a fix.

## Additional kit hardening

- Menu confirmations, copy-canvas clicks/drags and deferred actions bind to the
  opener UUID; another permitted player cannot reuse the captured session.
- Human-readable starter materials/counts are validated before configuration
  publication. Air, non-items, malformed counts, oversized stacks, empty/oversized
  metadata and noncanonical tier/slot keys are rejected. Reload validation does
  not deserialize native Bukkit item stacks on an asynchronous worker.
- Custom cooldown/XP fields must be bounded whole YAML numbers. Strings,
  fractional values and large integers cannot silently default, truncate or wrap
  into a free upgrade. Existing arbitrary Base64 native metadata still receives
  its full native decoding checks on the player's owner before charging.
- New queued command rewards retain `%player%` until dispatch, then resolve the
  same account's current name on its owner. UUID/tier/operation remain bound to
  the grant. Owner allowlists and separate recipient permission remain required.
- Native scenarios capture custom name, enchantment, custom model data and custom
  data; edit price/cooldown; compare exact preview/delivered metadata; rapidly
  confirm a paid full-inventory claim; retain private overflow; collect with
  auto-equipped boots/offhand; buy an XP tier; reject the next claim on cooldown;
  and inspect stopped SQLite ledgers and both completed command rewards.

## Automated evidence

**1,305 tests in 129 suites passed, zero failures/errors/skips**, including the
actual loopback PostgreSQL integration. The final build and packaging checks
completed successfully. PostgreSQL was stopped after testing.

The preceding full pass passed 1,303 tests before the last integer/reveal-rejection
regressions were added. A focused pass passed 131 tests. Preliminary test-worker
heap failures are retained; registry mocks now avoid recorded invocation growth
and workers recycle after eight test classes. These are test-harness changes,
not claims about production heap measurements.

The private evidence directory is `private/acceptance-20261016-audit-fixes/`.
`final-verification.json` records exact native runs, artifact hash and matching
source/build-input fingerprint. Native server logs and client JSONL remain
separate, including preliminary failures.

All **359 source/resource/build inputs** match the final build mirror. The public
JAR, private frozen copy and every successful native fixture share the SHA above.

## Native acceptance boundaries

All runs use fresh loopback-only plugin/player state with the built-in SQLite
economy and Minecraft **1.21.11**. Previously stopped terrain/binaries are copied
without playerdata, statistics or advancements. No helper plugin is installed.
The named platforms are Paper, Folia, Purpur and Spigot; exact successful runs
and check lists are recorded in the accompanying evidence summary.

| Exact JAR, Minecraft 1.21.11 | Native checks | Clean exit | Stopped kit/economy integrity |
| --- | ---: | --- | --- |
| Paper | 17 | 0 | 2/2 passed |
| Folia | 16 | 0 | 2/2 passed |
| Purpur | 17 | 0 | 2/2 passed |
| Spigot | 17 | 0 | 2/2 passed |

Counts include completion/integrity assertions, not 67 independent command
workflows. Folia checks rejection of cross-player native inventories rather than
performing the two foreign-inventory mutation tests. All four fixtures and the
local PostgreSQL service are stopped; their loopback ports are closed.

Stopped kit/economy databases must pass integrity checks. The account starts at
zero, receives 500, and finishes at exactly 300 after two 100-cost committed kit
grants. Rapid duplicate confirmation/cooldown attempts add no charge or reward;
there are two completed command rewards and no uncertain kit operations.

The harness waits for actual durable kit-save acknowledgement before reopening
the editor. Earlier fixed-delay attempts opened a fresh draft before the save
published; those failures are retained, not relabeled as product data loss.
Other corrected harness assumptions include ANSI-coloured native NBT output,
split legacy text components and the actual `ipbans` folder name.

## Upgrade and remaining limits

1. Stop the server; back up EssentialsDX and matching native player data together.
   Replace the old plugin JAR; do not leave two EssentialsDX JARs installed.
2. Review custom kit definitions: cooldown/XP values must be whole YAML numbers.
   Use the in-game editor for native item metadata. Do not edit encoded strings.
3. Review old pending command rewards around account renames. Already-rendered
   historic commands cannot safely be rewritten automatically.
4. Vanish's native visibility option controls entity plus tab visibility together;
   Bukkit's portable `hidePlayer` API does not separate these. Unsupported
   `hide-teleport-messages` was removed from defaults: EDX does not broadcast
   ordinary travel presence or intercept another plugin's broadcasts.

Minecraft player saves, kit SQL and economy storage are not one atomic
transaction. Uncertain crash outcomes remain quarantined for owner review,
not automatically replayed/refunded. Passing these tests does not certify every
possible crash instruction boundary or external command's downstream effects.

Unchanged source-level scaling risks from the audit remain: historical session
retention policy, whole-file profile persistence/linear lookup and moderation
history scans need long-duration/large-data benchmarking. No measured heap leak
or universal memory/security guarantee is inferred from short tests. Spigot
fresh-generation RTP remains guarded and requires pregenerated destinations.

The full 1.21.11–26.2 command/feature/version matrix, sustained multiplayer/load,
actual Pterodactyl relaunch, rendered Minecraft-client appearance/audio and
optional live integrations are not certified by this run. See the finite
[release checklist](RELEASE_GATES.md); these limits are not hidden by a rating.
