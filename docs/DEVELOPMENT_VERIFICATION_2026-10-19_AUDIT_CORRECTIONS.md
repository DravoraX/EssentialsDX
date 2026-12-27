# EssentialsDX 0.3.4 — audit corrections and 1.21.11 compatibility

October 19, 2026. The seven confirmed findings in the
[0.3.3 audit](FULL_AUDIT_2026-10-19.md) are fixed, with an additional enchantment
API compatibility defect discovered and fixed during native testing. This is
changed-path verification, not certification of every feature, version or workload.

## Exact artifact

- EssentialsDX-0.3.4.jar.
- Metadata `0.3.4-SNAPSHOT`, Java 21; **15,822,589 bytes**.
- SHA-256: `e766810e992aeb73cea68dcc9acdae91f3e79cca45dcce43e5b7beb589820353`.
- **273 renamed implementation classes**. Packaging checks preserve resources,
  notices and public entry points and reject duplicate entries, sources and private
  mappings. This is rename-only obfuscation, not encryption or a decompilation lock.
- All **370 source/resource/build/legal inputs** match the tested build mirror.
  The frozen mapping SHA-256 is
  `2423afc0daa35f212fa60f59998f978cfea1efcc60af9af984f4fafaec69d043`.
  The mapping remains private, never inside the public JAR.
- Three public home/warp API consumer classes compile against this exact
  obfuscated JAR plus Spigot API, not the normal build's implementation classes.

## Confirmed corrections

| Finding | Repair and evidence |
|---|---|
| F1 · Existing viewers retain revoked vanish bypass | Poll current permission on each viewer's owner using the existing global timer. Coalesce pending checks, refresh only changed policies, prune offline cache entries and guard retired sessions. Unit grant/revoke/reload/coalescing/close controls pass. All four native runs verify OP removal plus actual LuckPerms grants/revocations; Folia also separates the clients by more than 1,000 blocks. |
| F2 · Spectate-off throws outside spectator mode | Check the actual mode before `setSpectatorTarget(null)`. Already-off survival/creative/adventure remain unchanged. Genuine sessions preserve their original mode across target changes; quit clears the session. Untracked spectator mode falls back to survival. Native off succeeds on all four platforms; creative-session restoration is checked through client packets and native entity data on Paper/Purpur/Spigot. Folia's cross-player attachment restriction remains. |
| F3 · Non-colour name input/control text persists | Resolve only real named colours or exactly six hex digits; do not treat arbitrary MiniMessage tags as colour validators. Render the visible name as a literal text component. Unit invalid/valid controls pass; native unknown/newline rejection and valid aqua succeed on all four platforms. New nickname control characters are rejected before persistence. |
| F4 · Disabled RGB accepts repeated legacy hex | Check hash and repeated `&x`/section-sign hex forms, case-insensitively, including the expanded nickname. Unit supported-form rejection and enabled-RGB/named-legacy controls pass; native repeated-hex rejection passes on every platform. |
| F5 · God protection survives Utility disable | Damage protection consults the live Utility switch. The retained flag is suspended while disabled and restored if re-enabled; recipients do not incorrectly need a staff command permission. Unit transitions and actual native damage/health packets pass on all four platforms. |
| F6 · Chat warp discovery ignores curated listing | Chat `/warps` and automatic no-argument `/warp` use listed/allowed filtering with one menu snapshot. Typed permitted unlisted names still work; privileged deletion still manages all saved IDs. Unit controls and native hidden-list/no-auto-select/direct-travel checks pass. |
| F7 · Hub WARP ignores Warps dependency | Require Warps, its `commands.warp` switch and destination enabled/permission policy. Recheck during countdown, including changed mode/name/location. `/hub` replaces the base `/warp` permission, not the destination permission. Unit dependency/permission/change controls and native admission/success/mid-countdown-disable checks pass. |
| F8 · Enchant success/completion links a newer-only API | Replace `Enchantment.getKeyOrThrow()` with the stable `Keyed#getKey` contract in both callers. Two new unit tests check the contract and both classes' bytecode. Native clients select a real delivered sword, receive successful enchant feedback, and receive `sharpness` completion on all four platforms without linkage errors. |

Vanish permission reconciliation normally takes up to 20 ticks plus the viewer's
scheduled callback. Busy/paused regions can take longer: it is not atomic with an
external permission change. Existing join/toggle/module-retirement safeguards remain.
The change adds no per-player repeating timer, database lookup or chunk search.

## Automated verification and honest coverage

The final Java 21 run used `--rerun-tasks --offline --no-daemon` and passed
**1,367 tests in 134 suites**, **zero failures/errors/skips**, in **15m 33s**.
The actual isolated loopback PostgreSQL test ran and passed; it was not skipped
or replaced with mocks. Packaging and coverage generation also completed.
There are 37 additional regression cases relative to the 1,330-test audit baseline.

Measured final unit coverage is **9,468/14,390 executable lines (65.80%)** and
**5,467/10,185 branches (53.68%)**. Native executions are outside those counters.
Neither coverage nor successful shared routing tests prove every handler/GUI state.
The [117-command audit inventory](COMMAND_AUDIT_0_3_3.md) remains an explicitly
historical 0.3.3 snapshot, not a relabelled 0.3.4 acceptance certificate.

## Exact-JAR native results

Fresh loopback-only fixtures use built-in economy, real **LuckPerms 5.5.87**, fresh
plugin/player data and reused stopped binaries/terrain. No private fixture addon
is installed. LuckPerms JAR SHA-256:
`09d07b68965717976d2bab2f8d10436676f7c68d90bf6d24628cc0e5228bf406`.

| Minecraft 1.21.11 server | Targeted assertions | Owner/core assertion groups | Stopped core databases | Exit |
|---|---:|---:|---:|---:|
| Folia 14 · `529aabc` | 37 passed | 24 passed | 6/6 passed | 0 |
| Paper 132 · `c5eb079` | 37 passed | 24 passed | 6/6 passed | 0 |
| Purpur 2568 · `f57bd86` | 37 passed | 24 passed | 6/6 passed | 0 |
| Spigot/CraftBukkit 4598 · `56165ca-d74c5d8` | 37 passed | 24 passed | 6/6 passed | 0 |

That is **244 assertion groups across eight completed runs**, not 244 independent
features or every command argument. Owner/core checks include setup module activation,
green/red reload, invalid-file retry, live warp CRUD/import/reload, real permission
grant/revocation for completion, kit delivery, rapid-confirm sale accounting and
IGN maintenance access. All six core stores per owner fixture pass integrity and
foreign-key checks. Each sale ends at exactly **$300 with zero unresolved sales**.
Checked server logs contain no unexpected command/start/stop/linkage-error signatures.
These are named cached server builds, not a claim that they are the latest releases.

Opening Help/Homes/Warps/Kits/History verifies protocol opening, not rendered
appearance or every button. Most item commands remain no-runtime/linkage-error
smoke checks; this does not prove every metadata/overflow result. Enchant adds
explicit success/completion controls. Native delayed Hub travel is genuinely
cancelled by disabling Warps during its countdown, not only by evaluating a mock guard.

## Corrections to preliminary evidence

The first 0.3.4 candidate passed 1,365 automated tests but its native Paper run
exposed F8. It was **not published**. The old 0.3.3 Paper audit log also contains
that linkage error: its per-command smoke predicate checked only registry failure
references and missed `NoSuchMethodError`. The follow-up closes this audit gap;
the original report, hashes, red probes and logs are preserved, not rewritten.

That preliminary Paper run also had two test-harness false negatives: ANSI colour
codes surrounded the correct native mode value, and Peaceful regeneration restored
health before a late sample. The client packet showed creative restored; health
packets showed 17 then 18/19/20. The harness now strips ANSI for that assertion and
checks the full bounded damage-update sequence. These are not presented as plugin
repairs. Fresh final runs on the rebuilt artifact pass all checks. The enchantment
fix receives the complete suite rerun plus fresh exact-artifact native verification.

Evidence: `private/acceptance-20261019-audit-fixes/`, including phase-specific
logs/XML/coverage, the retained pre-compatibility JAR/mapping, eight final native
results, API compilation and `final-verification.json`. Frozen final artifact,
mapping and 370-input manifest are under `private/build-20261019-audit-fixes/`.
Earlier public JARs are unchanged. All disposable servers and PostgreSQL are stopped;
the final cleanup receipt checks their nine loopback ports.

## Upgrade and remaining boundaries

Stop the server, back up EssentialsDX and native world/player data together, then
install only the new public JAR. Do not load both versions or hot-reload plugin
bytecode. Existing owner configuration is preserved. Updated default wording for
`staff.spectate-off` and `nick.invalid-color` does not overwrite custom messages;
adopt it deliberately. Already saved malformed nicknames are not silently deleted:
use `/nick off` (or the authorized other-player form) to reset them.

Hub WARP now deliberately refuses a disabled/command-disabled/inaccessible warp.
Its configuration explains the dependency, destination permission and exact-name
unlisted behavior. Disabling Hub blocks its command but does not unregister command
ownership; its earlier misleading comment is corrected.

The remaining [release gates](RELEASE_GATES.md) stay finite and explicit. This run
does not certify the full **1.21.11–26.2** matrix, every command/GUI/failure scenario,
long-duration heap/load capacity, live Pterodactyl relaunch, rendered visuals/audio,
all external integrations/providers or all crash interleavings. Spigot fresh RTP
generation still requires the documented pre-generated neighborhood guard.
The prior audit's other risks remain visible: public-chat-only mute policy,
historical in-memory retention/capacity, optional cross-player PlaceholderAPI
ownership, module resource isolation, deliberate Folia restrictions and non-atomic
external effects. Built-in-only economy is the chosen deployment; no external
balance provider is required for these tests. No universal zero-bug, zero-leak,
dependency-security or production-readiness guarantee is inferred.
