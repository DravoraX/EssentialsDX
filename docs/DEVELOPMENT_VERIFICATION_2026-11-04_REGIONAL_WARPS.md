# EssentialsDX 0.4.2 — shared regional warps

November 4, 2026. This is the **0.4.2-SNAPSHOT development checkpoint**, with
separate tested standalone and regional-preview artifacts. It adds optional
shared regional warps and improves same-backend TPA metadata handling.

## Implemented change

Workers can opt into one shared logical warp library through
`modules/multiregion/config.yml:features.shared-warps`. The service implements
the actual private API 1.2 typed WARPS provider, uses the existing bounded player
write/capture queue and four-connection PostgreSQL pool, and opens no standalone
location store. It registers only while enabled with the Warps module. Selecting
a different provider refuses EssentialsDX's warp actions.

The regional descriptor adds `/warp`, `/warps`, `/setwarp` and `/delwarp`, reusing
the existing three command permission nodes. There are now 20 regional command
labels and 17 regional nodes, while the standalone catalogue stays at 120 labels
and 205 nodes. No command is granted automatically to ordinary players.

Save/delete confirmation menus show the reviewed change and use configurable
lime/red blocks. Actor permissions, configuration revision and local authority
are checked before accepting a write. Fences, warp revision, immutable edit
receipt and global change sequence commit in one transaction. Concurrent staff
cannot both replace the same reviewed version; delete/recreate also changes its
UUID. Replaying an edit returns the original result without changing the point
or sequence again. Receipt failure rolls back the complete edit.

The existing `modules/warps/menu.yml` controls spacing, centred short collections,
icons, textures, ordering, text and destination access. One metadata poll per
worker/second refreshes only current open menus on their player owners, after
committed changes. It adds no entity scan or per-view SQL poll. Delayed refreshes
cannot replace a different inventory. Shortcuts, foreign-owner clicks and rapid
duplicates cannot confirm. Destination permission checks also govern typed
`/warp NAME` travel, normal completion and countdowns; staff deletion completion remains
privileged. Text-only listing and curated discovery are preserved.

The final saved-warp revision check and the SUBMITTED travel intent share one SQL
transaction under the global metadata lock. A staff edit cannot slip between
that check and durable admission. Every movement still uses the approved SDK
TeleportService with `requireSafeBlock=true`. Changes after admission cannot
retroactively undo movement already owned by the SDK.

A detected backwards SQL sequence latches warp admission/provider reads closed
until restart, including when the database counter later catches up. Transient
ordinary database failures can recover on a later successful poll. Restore still
deduplicates its marker without copying an older global warp snapshot over SQL.

Same-backend TPA now derives region IDs from current LOCAL authority and reads
only cached immutable topology for display labels. It no longer needs two remote
session-directory requests simply to label two local participants. Both local
authority bindings are checked, and the recipient's visibility/authority is
rechecked on that recipient's owner before delivery. The SDK still performs live
destination admission for movement. This does not implement cross-backend TPA.

## Verification status

The final `full-release` phase passed **1,459 tests in 150 suites**, with **zero
failures, errors or skips**, including the real PostgreSQL integration suites.
Packaging verification passed for both artifacts, with **305 internal classes
renamed**. Neither artifact contains source files, private mappings or the
compile-only MultiRegionDX API JAR. The earlier `full-complete` run predates the
persistent backwards-revision pause and is retained as interim evidence only.

The new tests cover concurrent staff edits, immutable retries, stale revisions,
transaction rollback including the authority/sequence, capacity/schema refusal,
restore preservation, atomic travel admission, GUI access/gestures, permission/
provider/configuration changes, newer inventories, live refresh coalescing,
backwards sequence/catch-up, pure typed reads and same-backend TPA label safety.
Preliminary Gradle-pattern and Mockito-fixture failures are retained privately;
they were corrected before the final run, not hidden by skipping tests.

The exact standalone JAR passed **100 native groups**: 25 on each of Folia,
Paper, Purpur and Spigot **1.21.11**, with real LuckPerms 5.5.87. These are scoped
time/permissions/reload/menu checks, including the new default warp menu; they
are not every command's success/failure acceptance. **Three negative loading
cases** also passed: missing worker dependency, blocked private API and refusing
the standalone artifact on an integrated worker.

The exact regional JAR passed **153 groups** across three platform runs: **51
each on Folia, Paper and Purpur 1.21.11**. Each run used two matching workers,
Velocity and actual PostgreSQL/Redis with real LuckPerms 5.5.87. Required
capabilities were player-data, homes and warps. The read-only test probe verified
the selected typed providers on both workers. New warp checks cover remote open-menu refresh with a configured
EMERALD icon, real LuckPerms revocation during countdown, stale simultaneous
staff confirmations, reviewed rapid-click save/delete, actual SA-to-EU SDK warp
travel, restore preservation and remote deletion refresh. Existing home, RTP,
spawn, consent-based TPA, movement cancellation and inventory-transfer checks
also passed. After clean worker shutdown, eight independent checks per platform
(**24 total**) confirmed
home/edit/restore receipts, exact native sword counts and warp deletion/revision/
handoff receipts. All workers, proxy and fixture services stopped cleanly.

The first Paper attempt reached the homes dashboard but timed out
opening `/home set eubase`; no mutation had been submitted. Its logs and failed
receipt remain preserved. A read-only diagnostic replay opened the confirmation
with valid permissions, stable local authority and inventory; it deliberately
stopped before writing. That diagnostic is not counted as a passing acceptance
run or evidence that a product defect was fixed. The subsequent full repeat
used the original probe and unchanged artifact and passed all 51 groups and
eight stopped-data checks. **The first timeout's cause remains unexplained.**
It remains an explicit L1 diagnostic follow-up; the passing repeat does not
establish that the initial problem was fixed. Purpur passed its first full run.

| Platform | Final regional run | Regional groups | Stopped-data checks |
|---|---|---:|---:|
| Folia 1.21.11 | `cluster-1793796806732` | 51 | 8 |
| Paper 1.21.11 | `cluster-1793799112277` | 51 | 8 |
| Purpur 1.21.11 | `cluster-1793799308247` | 51 | 8 |

Each platform repeat uses a separate disposable realm, matching platform server
JARs and flat terrain copied independently of platform selection. Fixture pairing
renewal uses provisioning administration only, before Java startup; product code
never calls that private API. Test administration, failure-injection SQL and
diagnostic probes are private fixtures and are absent from both product JARs.

## Exact artifacts and provenance

The download folder and installation notes
contain both JARs and the unchanged verified November 2 control-plane hotfix.
Install one EssentialsDX variant per server; never install the compile-only API
JAR. Source version remains `0.4.2-SNAPSHOT`; the simpler distribution filenames
identify this development checkpoint, not a stable-production certification.

| Artifact | Bytes | SHA-256 |
|---|---:|---|
| Standalone `EssentialsDX-0.4.2.jar` | 15,947,053 | `1516d963e172f4ce899536cdfb12db457768c8be5d76c5b1ec2e41cac9454a03` |
| Regional `EssentialsDX-0.4.2-Regional-Preview.jar` | 15,942,340 | `7f01873a0ee10a244814466168f286d3358474d2c00545cff0af7cb577eaa8c9` |

The final verifier matched **408 frozen source/build inputs**, the pinned SDK,
private mapping, installed native JAR hashes, platform server JAR hashes, typed
probe hashes, all test receipts and the permissions guide. It checked all twelve
fixture ports were closed before copying the artifacts. The guide includes all
**205 standalone** and **17 regional** declared nodes, without missing entries.
The regional catalogue has 20 command labels; standalone remains at 120.
No MultiRegionDX product code changed for 0.4.2. The reused complete control-plane
hotfix bundle has SHA-256
`d7fc468f8c835a9705518f3c3441954e12210918a24f422116404358d53d73d7`.

Obfuscation renames internals; it does not prevent decompilation. Private mappings,
raw test logs and build-input receipts stay in the private evidence directories.

## Remaining scope

This is a regional preview, not a completed port of every standalone service.
Kits, economy, profiles/nicknames, moderation, signs and other stateful services
remain inactive on workers. Cross-backend TPA still requires a durable consent/
delivery subsystem. Automatic standalone-home/warp migration and general entry
routing are unfinished. The shared library is bounded at 1,000 warps, settings
require restart, and regional countdown/exact whole-height SDK safety applies.

Complete platform/version/feature acceptance, sustained capacity/memory and
retention work, native transfer-crash/power-loss cases, actual-host restart and
rendered/audio acceptance remain open. Existing completed evidence stays closed
within its original scopes; this change does not restart those workstreams or
certify the whole requested 1.21.11–26.2 range. Read [regional setup](MULTIREGION.md)
and the [release checklist](RELEASE_GATES.md).

Private evidence: `private/acceptance-20261104-regional-warps/`, including
`final-verification.json` and the retained Paper failed/diagnostic runs. Frozen
inputs, mapping and exact artifact copies: `private/build-20261104-regional-warps/`.
