# Engineering report — 4 September 2026

Historical build record. See [AUDIT_REPORT.md](AUDIT_REPORT.md) for the September 8 repairs, current test totals, runtime evidence and remaining limitations. Claims below apply to the September 4 artifact only.

## Current build

EssentialsDX is a GPL-3.0-only development build with 103 canonical command labels, 17 aliases, 21 modules,
44 packaged YAML resources, and 153 declared permissions. It is not certified for every requested server/version.
The latest full Java 21 build ran **97 tests: 97 passed, zero failures/errors/skips**, including the opt-in real
PostgreSQL test. Shaded, sources and Javadoc JAR tasks completed.

## Hardening delivered

- Separate other-player permissions for heal, feed, fly, god, speed, ping, inventory clearing and each game mode.
  Base and target grants are rechecked at deferred execution.
- Punishment action grants, role power and duration limits, self/equal/higher-rank protection, serious-case evidence,
  offence-specific escalation with final confirmation, appeal UUIDs, and revocation actor UUID/date/reason.
  LuckPerms ranks load asynchronously; offline rank checks fail closed without a supported rank provider.
- Strict whole-candidate YAML validation, last-good ZIP backups, preview/confirm reloads, stale-review rejection,
  exact file diagnostics and explicit startup-only settings. Old files inherit missing scalar settings without
  silently reintroducing removed entries in owner-controlled collections.
- The /edx setup owner inventory guides spawn/RTP/economy/module/appearance changes. Drafts are reviewed before
  saving. Permission templates create only new edx- groups; no players are assigned automatically.
- Optional SQLite/PostgreSQL balances and durable transaction records; exact BigDecimal values stored as text,
  ordered account locks, atomic two-account transfers and idempotent UUID replay.
- Explicit empty-target YAML-to-SQL import with a verified source backup. SQL sale intent/checkpoint records and
  reviewed credit recovery. Unknown inventory outcomes are retained, not silently retried or refunded twice.
- Strict YAML data reads, verified previous snapshots, forced temporary writes, serialized final saves, closed
  repository admission and worker shutdown before database teardown. JDBC registrations release the plugin loader.
- Real operation counts/timings/queues, slow-operation and failure counters, and end-to-end teleport latency.
  Heap usage is clearly labeled whole-server JVM heap, not plugin-specific memory.

## Bugs caught during this pass

Live tests were necessary: passing unit tests alone did not establish readiness.

1. Duplicate licence ZIP paths caused Paper to reject the shaded JAR before loading. Licence texts are now merged,
   retained and packaged once per path; the final JAR has no duplicate entry names.
2. Explicit Bukkit getter fallbacks ignored missing nested defaults in older configs, rejecting a valid upgrade.
   Effective defaults are now materialized, with regression coverage.
3. New history audit lines were serialized twice, causing MiniMessage to reject section-sign formatting.
   History templates now render once; the revoked-record GUI was reopened and its actual item lore inspected.
4. Sub-minute punishments displayed 0m. They now show seconds, including compound durations.
5. SQL sale capture exceptions could retain a busy gate. Capture failure now releases it without mutation.
6. Late sale callbacks could regress completed state. Database transitions now reject unsafe regressions.
7. A price below currency precision could consume items for a zero credit. Zero-value quotes no longer sell.
8. Native refunds could drop overflow before durable world saving. Rejected SQL credits instead retain exact item
   data in REVIEW for reconciliation; this is deliberately not an automatic refund guarantee.
9. Broken/missing YAML account balances could be skipped/reset before a later save. Economy loading now fails
   closed and preserves the source. YAML /eco set is a single locked mutation, not balance-then-deposit.

## Verification evidence

| Fixture | Observed result |
|---|---|
| Paper 1.21.11 build 132, Java 21.0.12.1, VaultUnlocked 2.20.2, LuckPerms 5.5.81, PAPI 2.12.3 | SQL enable/import/backup, non-op self/other permissions, helper duration refusal, higher-rank protection, recorded revocation, setup draft/review/save, stale draft rejection, reload preview/confirm, live sale and restart persistence passed |
| Paper live sale | Four diamonds removed, $400 credited once; $500 total balance survived restart; no pending sale remained |
| Paper history | Revoked record opened as a lime block with staff, reason, 30s duration, dates, full appeal UUID, revoker and audit reason in actual item lore |
| SQLite unit fixture | Concurrent transfer conservation, exact large balances, reopen/replay, rejected duplicate payloads, failed limits, migration protection and verified backup restoration passed |
| PostgreSQL 17.11-3 loopback fixture | Two independent pools, 200 attempted transfers, exactly 100 successful, no overdraft; cross-pool replay credited once; exact values survived reopen |
| PostgreSQL backup restore | pg_dump custom archive restored to a separate database; 201 transaction rows and balances 12.12345678 / 100 verified |
| Paper 26.2 build 121, Java 25.0.4.1 | Plugin enable, doctor/performance commands and disable passed; startup smoke only, not every command/integration |
| Folia 26.1.2 build 8, Java 25.0.4.1 | Plugin enable, doctor/performance commands and disable passed; startup smoke only |
| Folia 1.21.11 build 14, Java 21, VaultUnlocked/LuckPerms | Two five-minute four-client runs: 1,192 commands, matching replies, conserved balances; second run observed both region workers; local JFR recorded; sale/checkpoint/restart and clean shutdown passed. See [load testing](LOAD_TESTING.md) |

Earlier workstation checks on Paper/Folia 1.21.11 covered six distinct non-op deny/grant flows, native crafting,
anvil rename/XP use, help navigation and permission revocation before GUI actions. These earlier checks are useful
regression evidence, not a claim that every command was rerun against every later build.

All fixtures were offline-mode, loopback-only, empty operator lists. No production server was changed.
The first busy-host Paper run logged a vanilla classloading watchdog stall while toolchain extraction was running.
The Paper 26.2 host also logged Windows OSHI/Perflib errors outside EssentialsDX. These were not hidden, and those
runs must not be presented as clean performance benchmarks. Native menu packets are not rendered visual/audio QA.

## Remaining limitations and release gates

- Full Folia parity is not achieved: /near, cross-player inventory/ender-chest editing and spectator attachment
  retain explicit safety restrictions. Do not market these as fully implemented on Folia.
- Spigot/CraftBukkit runtime, every intervening 26.x version, final 26.3 and third-party economy plugin matrices
  are not certified. Final 26.3 is still a pre-release on this date.
- SQL covers economy only. Network-wide moderation, profiles, homes, Redis and a distributed network API are
  not implemented. ProtocolLib/raw packet protection and several requested integrations are still absent.
- Classic Vault calls remain synchronous. Native inventory checkpoint I/O runs on its owning entity thread.
  REVIEW/DEBIT_INTENT sales need manual reconciliation; no durable item-return mailbox exists.
- Configuration and spawn data are separate writes; setup reports partial failure if only one persists.
  Config backups do not make multi-file disk changes crash-atomic.
- YAML repositories retain full history/player data in memory. Large-history indexing/retention and broader
  load, network-partition, power-loss and long-running leak tests remain work.
- A four-client functional soak is not a capacity claim. No production-sized spark profile has been published.
- Some owner-wizard explanatory text and recovery diagnostics are authored in Java rather than fully externalized.
  Rendered Minecraft-client visual and audio review remains outstanding.

Subjective production-readiness rating: **8/10 for this development build**, not a security/performance certificate.
The concrete fixes and test evidence matter more than a numerical self-rating.
