# EssentialsDX — September 21 development verification

## Outcome and exact artifact

This is a **tested development build**, not a completed production certification.
It fixes the reproduced Folia RTP failure, adds bounded search admission/timeouts,
configurable shared travel countdowns, clearer module-editor recovery and safer
cross-player permission dispatch. The [54-section requirements audit](FULL_PROMPT_AUDIT_2026-09-15.md)
remains the baseline; this report does not silently mark its other gaps complete.

- JAR: `dist/development-20260921-rtp/EssentialsDX-0.1.0.jar`.
- Size: 15,570,972 bytes. Internal plugin version: `0.1.0-SNAPSHOT`.
- SHA-256: `cad09cf0be3b2747d764eaa1b39e1e418a0066c5e5df3750e5810960fffbcb16`.
- The previous September 16 distribution is preserved, not overwritten.
- New private source/build-rule snapshot, untransformed JAR, mapping, test XML,
  coverage and native logs: `private/build-20260921-rtp/`.
  Do not distribute that folder. The release JAR contains neither mapping nor source.
- [Upgrade/configuration instructions](RTP_TELEPORT_UPGRADE.md),
  [Pterodactyl restart setup](RESTART.md#pterodactyl--folia),
  [all commands](COMMANDS.md), [all permissions](PERMISSIONS.md).

## What was fixed

### RTP and chunk lifecycle

On the disposable Folia 1.21.11 server, pre-fix diagnostics reproduced unreadable
candidate chunks even after asynchronous generation completed. An initially valid
surface could also become unreadable before teleport handoff. Increasing attempts
alone did not address this lifecycle problem.

`PlatformScheduler` now retains a bounded, reference-counted plugin chunk-ticket
lease through terrain checks and teleport completion. Folia ticket promotion is
awaited through bounded region callbacks; blocks are never read from an unowned
or unloaded footprint. Overlapping operations share tickets and release only their
own references. Cancellation, rejected work, late I/O, completion and shutdown
have cleanup coverage. Debug reports the retained-chunk count.

RTP also has a server-wide admission cap (default eight), wall-clock search timeout
(default 30 seconds), one active search per player, sliced vertical checks and exact
fractional collision surfaces. Cancelling a native load does not free its admission
slot until the actual load settles. Rejected searches do not consume success cooldown.
The timeout covers searching, not the later travel warm-up. Diagnostic summaries
are opt-in and do not include player coordinates.

### Teleport presentation and permissions

Fresh shared default: five seconds with an orange/lime small-caps title. Homes,
warps, RTP, spawn, hub, utility, TPA and back have documented per-feature delay and
TITLE/ACTION_BAR/CHAT/NONE overrides. Zero delay and silent presentation are supported.
Existing saved delay values are preserved. OP bypass is explicit and can be disabled
for testing. Lifecycle placement stays immediate. Safety checks are not disabled.

Cross-player heal/feed/fly/god/speed/ping/clear/game-mode work now checks the actor's
permissions on the actor-owned scheduler and changes the target on the target-owned
scheduler. Delayed authorizations expire after one second. This is **not atomic**
against an external permission-manager change between those two callbacks. Async
reload/storage administration also returns permission queries to the sender's owner.
Base and `.others` grants remain separate; non-operators get no commands by default.

### Admin menu and restart guidance

The reported module error was a guard against unapplied disk edits. The guard remains:
one toggle must not silently publish unrelated files. The revised view names affected
files, provides an explicit error card/back button, guards duplicate saves and rechecks
permissions. Successful reviewed saves return to the updated module list. All 25
module cards have explicit default slots, including countdown.

The UI/UX skill informed status hierarchy, spacing, restrained timer updates and text
labels alongside colors. These are protocol-tested screens, not rendered-client signoff.

Pterodactyl/Folia setup is documented accurately: EXTERNAL requests a graceful shutdown;
Wings must supervise the relaunch. No panel key, remote shell or automatic host change
was added. Knowing the panel brand alone cannot prove clean-exit relaunch is enabled.

## Automated verification

Java 21.0.12.1, isolated build mirror
`C:/Users/ZenBook/.codex/tmp/edx-next-build-20260911`:

```text
gradlew.bat test verifyObfuscatedJar --offline --no-daemon --console=plain
```

Build successful. Source/configuration comparison: **256 files, zero differences**.

- **447 tests: 446 passed, 0 failed, 0 errors, 1 skipped**.
- PostgreSQL's optional external integration test was skipped, not passed.
- JaCoCo line coverage: 5,304 / 10,965 = **48.4%**.
- Branch coverage: 2,936 / 7,008 = **41.9%**. Neither is exhaustive coverage.
- **198 implementation classes renamed**; resource/notice preservation, stable entry
  points, duplicate-entry absence and no packaged source/mapping checks passed.
- Independent `ApiCompatibilityProbe.java` compiled against this exact transformed JAR
  and Spigot API with Java 21; no project source/class directory was on its classpath.

Regressions include native-load cancellation admission, timeout/late handoff, live RTP
guards, fractional landings, ticket reference counts/promotion/shutdown, countdown
inheritance/silence, owner-thread permission access, stale target authorizations,
invalid configuration preservation and exact conflicting-file reporting. The command
registry test iterates every canonical command plus aliases/namespaced aliases and
denies unprivileged execution/completion. It is not a real LuckPerms installation test
of every contextual permission or a functional test of all 108 commands.

## Native acceptance

Only user-authorized disposable fixtures were used. They bind to `127.0.0.1`, with
RCON/query disabled. Offline identities are test-only, not public-server advice.
All final-artifact native tests use the SHA-256 above, verified before deployment.

| Fixture | Server | Java | Storage |
|---|---|---|---|
| Folia, 25580 | 1.21.11 build 14, `529aabc`, two region workers | 21.0.12.1 | SQLite economy |
| Paper, 25579 | 1.21.11 build 132, `c5eb079` | 21.0.12.1 | YAML economy |

### Folia results

- Three-dimension RTP and module disable/enable passed. Warm-up bypass was disabled:
  each dimension emitted exactly 5/4/3/2/1 title updates before its destination packet.
  Observed request-to-arrival: Overworld 6.40s, Nether 7.70s, End 9.20s, including
  the five-second wait. These are local functional observations, not benchmarks.
- RTP diagnostics: Overworld one column/zero unreadable; Nether one column/30 surfaces
  with 29 unsafe surfaces rejected; End two columns/zero unreadable. Unsafe terrain
  was rejected rather than accepted just to make the test pass.
- After the three searches, debug showed active teleports **0**, retained chunks **0**,
  completed **3**, failed **0**.
- Balance, all six native workstations, home save/teleport/remove passed.
- Presentation checks passed: abbreviated amount, leaderboard ordering/layout/paging,
  shift-click lock, chat alternative, announcement, countdown/cancel, all four setup
  pages, six non-OP command denials and configured sound packets (14 in this run).
- An intentional out-of-band RTP YAML edit reproduced the admin failure. The screen
  showed a red error card, arrow back button and exact file. The module stayed enabled.
  Preview/confirm applied the reviewed disk edit; subsequent module off/on and RTP
  succeeded. The fixture's temporary attempt-count edit was then restored and reviewed.

Evidence in `tools/acceptance/`:

- `rtp-admin-25580-1789990047699.jsonl`
- `runtime-smoke-25580-1789990113179.jsonl`
- `presentation-25580-1789990135920.jsonl`
- `rtp-admin-25580-1789990196701.jsonl` (intentional conflict/recovery)

An earlier test process was absent after the conversation resumed; its startup log
is preserved separately and is not counted as graceful-shutdown evidence.

### Four-region workload and actual restart

`multi-region.cjs 25580 120`, with `EDX_CROSS_PLAYER_HEAL=1`, passed 59 rounds:
**236 commands**, comprising 80 balance queries, 80 payments and 76 heals targeting
the next player's separate region. All expected replies matched, all clients stayed
connected through the workload, and the log analyzer found no unexpected replies.
Players were at x=1024.5/2048.5/3072.5/4096.5, y=-60, z=0.5. The server had two
region workers configured; command-issue logs in this light run were observed on
one worker. This establishes separated-region functional behavior, not saturated
parallel execution, real LuckPerms revocation behavior or large-network throughput.
Evidence: `soak-25580-1789990248609.jsonl`. A read-only SQLite check after shutdown
found exactly **80 successful TRANSFER records** in the workload's timestamp window,
all four balances at **1000.00**, and `PRAGMA integrity_check` returned `ok`.

`restart.cjs` then passed the real `/restart` → `/restart confirm` flow: title
subtitles 5/4/3/2/1, final restart title, graceful disconnect, clean JVM exit,
one external relaunch, reconnect and persisted 2500.00 balance. The plugin logged
supervised shutdown, disabled normally, closed its SQL pool and saved all worlds
and player data. Evidence: `restart-25580-1789990433358.jsonl` and
`private/build-20260921-rtp/native/folia-final-boot-1.log`.

The external process was the bounded **test-only** `restart-fixture.ps1` supervisor,
not Pterodactyl. It launches at most two sequential JVMs and refuses nonzero-exit
retry. The fixture temporarily acknowledged external supervision in utility YAML;
the production default remains false. The test acknowledgement was set back to false
after stopping the fixture. No live panel/server settings were changed.

Following the relaunch, a different disposable test player (`DXRegion0`, with no
previous starter upgrade) passed inventory/armor/offhand kit capture, cooldown editing,
confirmed claim, auto-equip, exact custom-name/enchantment/model/custom-data round trip,
private overflow with a full inventory, overflow recovery and the XP tier upgrade.
The read-only persistence check then confirmed the owner's 2500.00 balance, all four
region balances at 1000.00, saved kit metadata and the owner's previous tier upgrade.
Evidence: `kits-25580-1789990526320.jsonl` and
`persistence-25580-1789990577954.jsonl`. The new kit capture happened after restart;
it is not counted as a second restart-persistence test of that new grant.

Folia's second boot ended with normal console `stop`, exit code 0, SQL pool closure
and complete world/player saves. Final debug retained chunks and queued writes were
zero. Both completed boot logs are preserved in the private native evidence folder.

### Paper results

The same obfuscated JAR passed on Paper 1.21.11 build 132:

- Admin module off/on and all three RTP dimensions, each with exactly 5/4/3/2/1
  titles before movement. Request-to-arrival observations: Overworld 6.23s, Nether
  11.47s, End 6.20s, including warm-up. No unreadable candidate columns were reported;
  Nether rejected 194 unsafe surfaces before finding safe ground.
- Balance, six native workstations and home create/teleport/delete.
- The full presentation harness: ranking/paging/spacing, shift-click rejection,
  abbreviated money, chat alternative, announcement/countdown/cancel, all setup
  pages, six non-OP denials and 14 sound packets.
- Kit metadata/armor/offhand capture, cooldown editing, confirmed claim, auto-equip,
  full-inventory overflow/recovery and a fresh test player's XP tier upgrade.
- Read-only balance/kit/tier checks. This last check occurred in the same boot after
  the kit test, so it is not counted as an additional crash/restart test.

Evidence:

- `rtp-admin-25579-1789990766756.jsonl`
- `runtime-smoke-25579-1789990807605.jsonl`
- `presentation-25579-1789990828541.jsonl`
- `kits-25579-1789990857478.jsonl`
- `persistence-25579-1789990908774.jsonl`

No plugin exceptions or Folia ownership failures were found in the completed native
flows. These checks observe actual server behavior and packets; they do not certify
the visual appearance in a rendered Minecraft client or subjective sound quality.
Desktop memory pressure and cold-start time make these fixtures unsuitable for a
published performance benchmark. No spark capacity result is claimed.

Paper ended with normal console `stop`, exit code 0, and all dimensions saved.
Final debug reported four completed teleports (three RTP plus home), zero failed
teleports, zero active teleports and zero retained chunks. The final log is
`private/build-20260921-rtp/native/paper-final.log`. Both disposable servers are
stopped; no production process was changed. Thirteen acceptance JSONL logs are
also copied into the private native evidence directory.

## Remaining release gates and honest ratings

Still missing/partial: maintenance/IP bans, `/tpaauto`, dedicated persistent walk/fly
speeds, `/clearhistory`, evidence-conversation/punishment Discord workflows, kit command
rewards, punishment durability/region ownership and multi-file crash recovery. The
deliberate Folia restrictions in [FOLIA.md](FOLIA.md) remain. This increment addresses
RTP admission/timeouts/fractional surfaces, common local teleport presentation and
utility permission-provider dispatch; it does not complete the entire requirements list.

Still needed before production certification: every command/punishment flow, forced
crash-at-commit tests, real disconnect-during-sale tests, rendered visuals/listened audio,
long-duration leak/retention tests, large-network profiling/capacity testing, exact-artifact
Vault/LuckPerms/Discord/PostgreSQL integration and the full 1.21.11–26.2 platform matrix.
Historical Spigot/Purpur/newer-version results do not certify this newer JAR. Actual
Pterodactyl relaunch remains host-specific even after a local supervisor test passes.

Ratings below are engineering judgments against the requested production goal, **not
measured guarantees or a third-party security audit**:

| Area | /10 | Reason |
|---|---:|---|
| RTP/local teleport correctness | 8 | Reproduced defect fixed; deterministic and three-dimension Folia checks; arbitrary worlds still need validation |
| Configuration/admin usability | 8 | Safe review and actionable recovery; multi-file crash recovery remains incomplete |
| Permission boundaries | 8 | Explicit default denial, separate capabilities and owner dispatch; external contextual revocation still needs integration testing |
| Visual design/presentation | 7 | Consistent configurable small caps, gradients and spaced menus; no rendered-client/audio signoff |
| Storage/moderation completeness | 6 | Useful recovery and moderation policy foundations, but major requested durability/workflow gates remain |
| Performance/reliability evidence | 6 | Bounded work and cleanup tests; short desktop checks cannot establish network capacity or absence of leaks |
| Broad version/platform certification | 5 | Primary native fixtures covered incrementally; complete requested matrix not certified |
| Overall production readiness | **6** | Improved development build, still not suitable for an unqualified production-ready claim |

Obfuscation raises reverse-engineering effort but cannot prevent decompilation, source
reconstruction or modification. This build does not add hidden PIN comments, remote
unlocking or a claim that AI tools can be forced to enforce ownership. Passing checks
do not prove the absence of all backdoors, security defects or memory leaks.
