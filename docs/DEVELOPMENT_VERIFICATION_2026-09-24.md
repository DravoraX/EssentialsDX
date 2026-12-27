# EssentialsDX — September 24 recovery verification

## Status

Development artifact: EssentialsDX-0.1.0.jar.
Native acceptance continued on September 25. **This is not production certification.**
The previous delivered build is preserved and recorded in
[September 23 verification](DEVELOPMENT_VERIFICATION_2026-09-23.md).
The [requirements audit](FULL_PROMPT_AUDIT_2026-09-15.md) remains the wider baseline.

## Changes

- Plugin-managed configuration save groups now have a local SQLite recovery journal
  with before/after snapshots and checksums. Uncommitted groups roll back and committed
  groups finish before startup loads configuration/defaults/repositories. Unexpected
  external edits stop recovery without being silently replaced.
- The setup wizard's reviewed settings and captured regular/first-join spawns share
  one recovery decision. A pending location-storage path change requires a restart
  before editing spawns. Invalid/stale drafts do not publish changes.
- Setup disk work no longer holds the location reader lock. Competing location
  changes receive a clear busy response. An uncertain setup save prevents subsequent
  location saves, including shutdown flushes, from overwriting recovery evidence.
- Command/home-menu storage-pause feedback is actionable, and the home view permits
  a later retry with renewed validation. Doctor/support diagnostics expose only the
  recovery pause state, not private snapshot contents.
- Storage-path validation rejects repository/configuration/backup/SQLite-sidecar
  collisions, case aliases and existing hard links, reserved paths, directory targets,
  traversal and unsupported linked paths. Explicit SQLite economy reuse of its own
  legacy ledger remains supported. Filesystem metadata is reused only within one
  validation pass, never across reloads or saves.
- Updated setup/storage YAML comments and the [recovery guide](STORAGE_RECOVERY.md)
  explain owner recovery steps, restart requirements and journal privacy.

## Automated verification

Final candidate SHA-256:
`b8a9d6fecaff5ae5dfeca0a9d59c685c61e13b1c171cf55c52892b82d79011e6`.
Size **15,633,651 bytes**; internal version `0.1.0-SNAPSHOT`.

Java 21.0.12.1; full `test verifyObfuscatedJar --offline --no-daemon
--console=plain --max-workers=1` build succeeded in **3m36s**.

- **505 tests: 504 passed, zero failures/errors, one optional PostgreSQL skip.**
- **278 source/resource/test files** match the build mirror, zero differences.
- **222 implementation classes renamed**. Packaged resources/notices, duplicate-entry
  checks and absence of Java sources/private mappings passed verification.
- Independent API consumer compiled against the exact obfuscated JAR plus Spigot API,
  without project source or normal class output on its classpath.
- Line coverage **5,975 / 11,790 (50.7%)**; branch coverage
  **3,352 / 7,718 (43.4%)**. This is not complete feature coverage.
- The same 41 configuration tests took 89.26s after the per-pass metadata optimization
  versus 207.829s before. These shared-laptop suite times are not an isolated microbenchmark
  or a production capacity claim.

New tests cover abrupt subprocess termination before any replacement, between files,
after all replacements but before the decision, after commit, and during recovery
itself. Additional tests cover checksums, conflicts, orphaned records, newly created
file rollback, reviewed setup transactions, reader responsiveness, shutdown protection,
storage path collisions and expected busy feedback. Production code has no configurable
crash trigger; fault checkpoints are test-injected and the offline native helper is
not packaged in the plugin.

## Native verification

Only disposable loopback fixtures are in scope; no live server or hosting-panel
settings were changed. Each final result below must use the exact hash above.
Protocol GUI/sound/title checks do not certify rendered visuals or listened audio.

### Folia recovery

Folia 1.21.11 build 14 (`529aabc`, two region workers) recovered a deliberately
interrupted three-file transaction at `REPLACED_FILE:0`. Startup reported
`ROLLED_BACK`; every original SHA-256 matched, the pending header/entries were zero,
and `integrity_check` returned `ok`. Evidence:
`private/build-20260924-recovery/native/folia-recovery-1790232313613-verified.json`.

That server process was absent after a multi-hour pause; its log ends after startup
without a clean shutdown record. A later bot connection received `ECONNREFUSED` and
is **not counted as successful gameplay acceptance**. The recovery startup log is
retained as `folia-final-recovery-interrupted.log.gz`. A fresh boot at 15:08 reused
the recovered files without another recovery replay. The following passed on that
boot, followed by a clean shutdown with exit code 0:

- Wizard settings + regular/first spawn commit, live appearance update and restoration;
  `/edx doctor` reported file recovery Ready.
- Admin module disable/enable; Overworld, Nether and End RTP, each with title countdowns
  5/4/3/2/1. Local request-to-arrival times were 7.930s, 8.855s and 8.858s including warm-up.
- Balance, all six native workstations, home creation, teleport and removal.
- Permission inspector, RTP doctor, private support report, non-OP denials, report/case
  creation, assignment, evidence, appeal, correction, closure and audit; temporary mute,
  enforced chat denial, copyable punishment UUID and audited revocation.
- Existing kit metadata/tier and balances, including the four region accounts.
- Two rapid sale requests for four diamonds produced one COMPLETE sale and one $400
  credit. Two $123.45 transfers conserved balances; one $400 withdrawal restored the
  fixture funds. SQL records were inspected directly, not inferred from chat alone.
- Leaderboard spacing/order/paging and shift-click rejection, chat fallback, abbreviated
  money, announcement title, countdown/cancel, all setup module pages, six non-OP denials
  and 14 configured sound packets. This is protocol evidence, not rendered-client QA.

Final clean-run evidence is `folia-final-gameplay.log` plus these acceptance logs:

- `setup-transaction-25580-1790255376714.jsonl`
- `rtp-admin-25580-1790255404818.jsonl`
- `runtime-smoke-25580-1790255451511.jsonl`
- `moderation-diagnostics-25580-1790255475510.jsonl`
- `persistence-25580-1790255498388.jsonl`
- `economy-ledger-25580-1790255510575.jsonl`
- `presentation-25580-1790255538238.jsonl`

The completed flows produced no plugin exceptions or region-ownership errors in the
retained log. This short run does not certify long-duration memory stability.

### Paper recovery and regression

Paper 1.21.11 build 132 (`c5eb079`) recovered the opposite interruption point:
the journal's `COMMITTED` decision existed, but cleanup had not completed.
Startup reported `COMPLETED`; all three intended hashes matched, pending rows
and entries were zero, and recovery database integrity was `ok`. Evidence:
`paper-recovery-1790255480855-verified.json` in the same private native folder.

The final artifact passed wizard saves, admin toggles, all three RTP destinations
with 5/4/3/2/1 titles, six workstations, home save/teleport/remove, moderation/cases,
permission diagnostics, persisted balances/kit metadata and the presentation suite
(including 14 sound packets). RTP observations were 6.302s Overworld, 8.749s Nether
and 9.288s End, including the five-second warm-up.

Recovery, economy and moderation SQLite integrity checks were `ok`. The existing
legacy-economy migration ledger was reused, not reimported. Shutdown completed
normally with exit code 0. No plugin exceptions or ownership errors appeared in
the completed flows. End-of-run diagnostics reported zero retained teleport chunks
and zero queued writes. Local configuration-save maximum was 376.33ms, moderation
commit maximum 12.80ms and profile-save maximum 154.50ms; these are shared-laptop
observations, not a network throughput claim. The 503 MB memory display correctly
describes the whole server JVM, not plugin-only usage.

Evidence: `paper-final-recovery-gameplay.log`, plus:

- `setup-transaction-25579-1790255709925.jsonl`
- `rtp-admin-25579-1790255736891.jsonl`
- `runtime-smoke-25579-1790255782857.jsonl`
- `moderation-diagnostics-25579-1790255807439.jsonl`
- `persistence-25579-1790255830106.jsonl`
- `presentation-25579-1790255839221.jsonl`

### Spigot regression and RTP failure

Spigot 1.21.11 (`4598-Spigot-56165ca-d74c5d8`) passed reviewed setup changes,
both spawn captures, appearance restoration, balance response, all six native
workstations, home save/teleport/removal and admin module disable/enable on the
exact final artifact. This is Spigot, not independent standalone CraftBukkit testing.

Fresh-world Overworld RTP reached its destination in 13.219s. The server logged a
12.968s tick delay. During Nether RTP the client reached its 30-second keepalive
timeout and disconnected; the server later logged a 23.891s tick delay and a closed-
channel warning. **The RTP suite failed; End was not reached.** A server-side
completed-teleport counter does not turn the disconnected client into a passing test.
Spigot's synchronous chunk-generation fallback remains a production release gate;
Paper/Folia's successful asynchronous checks do not certify this path. Pregenerating
worlds may reduce generation work but has not been validated as a fix by this run.

Shutdown completed with exit code 0, zero retained teleport chunks and no queued
writes. Doctor correctly reported the fresh default moderation IP-hash salt warning;
owners must configure a private salt before production. Evidence:
`spigot-final-gameplay.log`, `setup-transaction-25583-1790256237797.jsonl`,
`runtime-smoke-25583-1790256265002.jsonl` and the failed
`rtp-admin-25583-1790256287249.jsonl`.

### Purpur regression — September 25

Purpur 1.21.11 build 2568 (`f57bd86`) passed reviewed setup/settings and both
spawn captures, appearance restoration, balance, six native workstations, home
save/teleport/removal, admin module disable/enable and RTP in all three dimensions.
Observed request-to-position times were 0.759s Overworld, 2.207s Nether and 6.679s
End. These fresh-fixture OP checks used the default countdown bypass; they are not
additional five-second countdown tests. Paper/Folia countdown evidence is above.

The first setup attempt failed because the delayed first-join welcome inventory
appeared during asynchronous setup validation. The setup guard did not replace
that newer inventory, and the old harness mistook it for setup. The harness now
closes the initial inventory and requires the setup title and spawn item before
clicking. Its subsequent returning-player run passed. The failed first-join run is
preserved; this does not certify every welcome/setup interaction under load.

The September 24 startup process was no longer running on September 25 and had no
recorded shutdown. It is archived separately as `purpur-interrupted-startup.log`.
All gameplay results above are from the fresh September 25 boot, which shut down
cleanly with exit code 0. The log contains no plugin exceptions or tick-delay
warnings. Diagnostics reported zero retained teleport chunks and queued writes,
file recovery Ready, and the expected unsafe default IP-hash-salt warning.

Evidence: `purpur-final-gameplay.log` and:

- `setup-transaction-25584-1790317035007.jsonl` — failed first-join harness attempt.
- `setup-transaction-25584-1790317129900.jsonl` — passed with explicit screen checks.
- `runtime-smoke-25584-1790317146191.jsonl` — passed.
- `rtp-admin-25584-1790317162725.jsonl` — passed.

The delivered JAR and Purpur fixture hash match the final candidate. All disposable
servers were stopped after these checks; no live-host configuration was changed.

## Remaining boundaries

- Recovery covers plugin-owned configuration groups and setup locations, not raw
  external editor changes or every ordinary home/profile save. Files become visible
  one at a time during commit; startup recovery reconciles the group. This is process-
  crash recovery, not a universal power-loss/filesystem guarantee. Use one server per
  data directory on a local atomic-replacement filesystem.
- Recovery snapshots can contain private configuration. Preserve the whole stopped
  directory, including recovery SQLite/WAL/SHM files; never upload the journal publicly.
- Native inventory saves and SQL cannot form one transaction. External Vault providers
  also lack a universal idempotent commit API. The documented manual review states
  remain necessary; no zero-loss/zero-duplication promise is made.
- The complete Folia/Paper/Purpur/Spigot 1.21.11–26.2 feature matrix, rendered visuals,
  external integration installations, native crash-at-sale cases, long memory soaks
  and representative large-network profiling remain open. Deliberate
  [Folia restrictions](FOLIA.md) still apply.
- Earlier missing features include maintenance/IP bans, `/tpaauto`, dedicated persistent
  walk/fly speeds, `/clearhistory`, kit command rewards, a complete case GUI and a durable
  Discord notification outbox. This increment does not claim to add those features.

Obfuscation increases reverse-engineering effort; it cannot prevent decompilation or
force another tool to ask for a PIN. No hidden unlock service or remote-control hook
was added. Passing tests cannot prove zero memory leaks or security defects.

## Readiness judgment

**Overall production readiness remains 6.5/10**, a risk-weighted engineering
judgment rather than a measured guarantee. Grouped configuration recovery is a
substantial improvement, but the reproduced Spigot timeout, incomplete version
matrix, inventory/economy crash reconciliation and missing requested features
prevent a higher production rating. Visual quality has not received rendered-client
signoff; passing menu packets does not establish that every screen looks correct.
