# EssentialsDX — September 16 development verification

## Outcome and artifact

This increment adds and fixes economy/presentation features from the September 15
audit. It is a **tested development build, not a production-certified release or
completion of all 54 sections**. See [the change/configuration guide](PRESENTATION_UPGRADE.md)
and the preserved [full requirements audit](FULL_PROMPT_AUDIT_2026-09-15.md).

- Delivered JAR: `dist/development-20260916-presentation/EssentialsDX-0.1.0.jar`.
- Internal plugin version: `0.1.0-SNAPSHOT`; the friendly filename is intentional.
- SHA-256: `eb8e0522c51d5c88f6bf38a1423fcdc383fccc4812e7a2026f255c4a8555af91`.
- Older distribution artifacts remain unchanged. Private mappings are not in the
  delivered folder or JAR. The current mapping and test XML are retained in
  `private/build-20260916-presentation/`; do not publish that directory.

## Implemented in this increment

- Safe `k/m/b/t` command amounts, expanded before rounding and bounded before
  expensive conversion. Existing account limits and payment confirmation remain.
- Configurable `/baltop` GUI: eight spacious cards, snapshot pagination, optional
  filler, loading/error states, bounded concurrent queries, permission/lifecycle
  checks, and chat fallback. Already-available online skins are copied on their
  owner's region and only when the viewer can see that player; no skin HTTP fetches.
- Built-in leaderboard scans run off player-region threads. YAML uses a bounded
  top-k heap rather than sorting every account. Provider APIs retain their own
  documented threading and leaderboard limitations.
- Independent announcement-group schedules and `/announcement title | subtitle`.
  Recipient permission checks and presentation execute on recipient-owned regions.
- A separate configurable `/countdown [seconds|cancel]` presentation module.
  It never runs commands or restarts the server. Reload/close/cancel invalidate
  old callbacks; elapsed-time calculation avoids catch-up bursts after lag.
- Fixed the setup wizard's 24-slot module overflow by paging all 25 modules, eight
  per page. Fixed shared sound handling so `NONE` actually mutes that sound.
- Added strict validation and commented, ASCII-headed YAML for the new settings.
  Command, help and permission guides cover 108 labels and 183 declared nodes.
- Stronger internal-package obfuscation with class-name-string adaptation, while
  preserving public APIs, event hooks, enum persistence, resources and notices.
  This is a reverse-engineering deterrent, not an undecompilable or PIN-locked JAR.

The UI/UX review influenced spacing, explicit navigation and loading/error feedback;
states do not rely on red/green alone. Small caps and red/orange/lime branding are
used for authored labels without changing player names or numeric values.

## Automated build evidence

Java: Amazon Corretto 21.0.12.1. Isolated build mirror:
`C:/Users/ZenBook/.codex/tmp/edx-next-build-20260911`.

`gradlew.bat test verifyObfuscatedJar --no-daemon --console=plain --no-build-cache --offline`
completed successfully. All 248 source/configuration files checked against the
mirror were byte-identical before native testing.

- 424 tests: **423 passed, 0 failed, 0 errors, 1 skipped**.
- The skipped optional PostgreSQL integration test is not a PostgreSQL pass.
- JaCoCo whole-project line coverage: 5,063 / 10,675 = **47.4%**.
- Branch coverage: 2,795 / 6,809 = **41.0%**. These are not exhaustive coverage.
- Obfuscated-package verification: **192 renamed classes**, resources/notices
  preserved, no duplicate entries, Java source or private recovery mapping packaged.
- `tools/verification/ApiCompatibilityProbe.java` compiled against this exact
  transformed JAR and Spigot API using Java 21.

New regressions cover amount suffixes and hostile inputs, ranking pagination and
late callbacks, hidden-player skin privacy, heap ranking with 1,500 tied accounts,
announcement intervals/permissions/reload, countdown cancellation/lag/lifecycle,
setup pagination, `NONE` sound handling and last-good configuration preservation.

## Isolated native acceptance

The owner authorized disposable servers and accepted their Minecraft EULA. Both
fixtures bind only to `127.0.0.1`, with RCON/query disabled. Offline authentication
is solely for local protocol-test identities; these are not public-server settings.
No production server or real player inventory was modified.

| Fixture | Exact server | Economy | Java |
|---|---|---|---|
| Paper, port 25579 | 1.21.11 build 132, `c5eb079` | Built-in YAML | 21.0.12.1 |
| Folia, port 25580 | 1.21.11 build 14, `529aabc` | Built-in SQLite | 21.0.12.1 |

Folia was explicitly configured with two region worker threads. The same JAR hash
above was copied into both servers before these checks.

Both servers passed:

1. Abbreviated economy adjustment and correctly ordered offline leaderboard rows.
2. Eight-card layout, empty spacing, next/previous navigation and shift-click lock.
3. `/baltop chat`, announcement title/subtitle packets, countdown 3/2/1/0 and cancel.
4. All four setup-module pages, without applying the test draft.
5. Non-op denial/command hiding for `/baltop`, `/announcement`, `/countdown`, `/kit`,
   `/home`, `/heal`; no unauthorized inventory opening or broadcast.
6. Configured sound packets (Paper 14, Folia 23 during presentation checks).
7. Balance, six native workstation screens, home creation/teleport/removal.
8. Kit inventory/armor/offhand capture, cooldown editor, confirmed claim, auto-equip,
   exact custom-name/enchantment/model-data/custom-data round trip, full-inventory
   private overflow and recovery, and the bundled XP tier-upgrade preview.

Evidence under `tools/acceptance/`:

- `presentation-25579-1789537841461.jsonl`
- `presentation-25580-1789537851565.jsonl`
- `runtime-smoke-25579-1789537926244.jsonl`
- `runtime-smoke-25580-1789537936936.jsonl`
- `kits-25579-1789537974929.jsonl`
- `kits-25580-1789537985492.jsonl`

The first presentation attempt failed a harness assertion: its component parser
discarded translation keys, so a legitimate hidden-command denial looked like an
unrelated message. The parser now preserves compact text and translation keys and
explicitly checks `command.unknown.command` or a permission denial, plus absence
of side effects. Both reruns passed without weakening production permissions.

These are real server/protocol checks, not a rendered Minecraft-client inspection
or a listening review of audio quality. They do not exercise every feature.

## Four-region Folia run and persistence

`multi-region.cjs 25580 120` completed a two-minute functional workload with
`DXRegion0..3` positioned at x=1024.5, 2048.5, 3072.5 and 4096.5, y=-60, z=0.5.
With view/simulation distance 3 these players were deliberately separated; the
server log confirms two configured Folia region worker threads.

- 59 rounds, **236 commands**: 80 balance queries, 80 payments and 76 self-heals.
- All four clients stayed connected through the workload; every expected command
  response matched its acknowledgement count. The harness now fails for missing
  acknowledgements rather than treating submitted commands as successful work.
- The SQLite ledger contains **80 successful transfers**, no failed transactions,
  and all four account balances equal **1000.00** after the payment ring.
- A read-only SQLite `PRAGMA integrity_check` returned `ok`.
- Evidence: `tools/acceptance/soak-25580-1789538018512.jsonl`.

The fixture processes were no longer running when the conversation resumed later
that day; their acceptance logs were preserved before starting them again. This
was not a controlled crash-at-commit experiment and is not counted as one.
Fresh-start native checks then passed on both servers: the owner's 2500.00 balance,
saved kit custom name/enchantment/model data/custom data, and the XP tier upgrade
survived. All four Folia balances were also confirmed through the plugin after boot.

- `tools/acceptance/persistence-25579-1789555952048.jsonl`
- `tools/acceptance/persistence-25580-1789555952048.jsonl`

The acceptance logs contain no plugin exceptions or Folia ownership failures in
these tested flows. Expected warnings include the loopback fixture's offline mode
and Paper's notice that newer Minecraft releases exist. Debug output correctly
labels heap as whole-server JVM memory, not plugin memory. It also recorded slow
save/transaction outliers; this short desktop run is not a performance benchmark
and no spark profile or capacity claim is published.

Private server evidence is retained under
`private/build-20260916-presentation/native/`.
Both fresh-start fixtures were then stopped with their normal console `stop`
command, exited with code 0, and completed player/world saves. Folia also logged
successful SQL pool closure. No disposable test server remains running.

## Remaining release gates

The requirements audit still contains missing functionality and safety work. In
particular: maintenance/IP bans, `/tpaauto`, dedicated persistent walk/fly speeds,
`/clearhistory`, evidence conversation/punishment Discord workflows, kit command
rewards, RTP global admission limits/timeouts/fractional surfaces, punishment
durability/region ownership, multi-file crash recovery, and common teleport
presentation remain open or partial. Cross-player utility permission-provider
thread safety and deliberate Folia restrictions remain documented in [FOLIA.md](FOLIA.md).

Not certified by this run: all commands, all punishment flows, restart/relaunch
supervision, forced-crash recovery, disconnect-during-sale behavior, rendered
visuals, long-duration memory stability, large-network capacity, external
Vault/LuckPerms/Discord installations, PostgreSQL, Spigot/Purpur on this exact
artifact, or the complete requested Minecraft version range.

Do not interpret a passing short functional test as proof of no memory leaks,
no possible security defects, or universal Folia compatibility.
