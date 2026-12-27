# October 5 case-desk verification — 0.2.8

Development checkpoint, not production certification. Public artifact:
`dist/development-20261005-cases/EssentialsDX-0.2.8.jar`.
Internal version: `0.2.8-SNAPSHOT`; 15,722,189 bytes; SHA-256:
`679a9a0f9a2a97297cde311170a73aa27213e6818ea2d4224afa608c3a17697a`.

## Delivered work

`/cases` opens a configurable staff desk; `/cases gui [page] [open|closed|all]`
selects a page/filter. Explicit chat/console commands remain available. The new
bannered `modules/moderation/case-menu.yml` explains permissions, layout, icon
overrides, private-input limits and confirmation semantics. Help/command/permission
guides include the workflow. There remain 114 canonical commands and 25 modules;
packaged YAML count is now 57.

The UI/UX skill guided spacious three-column cards, semantic colors plus labels,
explicit loading/back/cancel states and a separate review screen. Titles retain
small caps with red/orange/lime gradients. Report, evidence, appeal and audit text
have complete eight-line reader pages rather than oversized/truncated tooltips.

GUI claim-self/note/evidence/appeal/close/reopen actions compare the exact reviewed
case revision on the serialized worker. A concurrent edit or replay cannot add
another change/audit. Case state, immutable audit and eligible notification commit
together before success. Rapid/shortcut/drag transfers are cancelled; accepted
clicks are single-use and transition after the inventory event.

SQL pages load at most twenty payloads, with full counts; all audit pages remain
reachable. An ordered index avoids sorting all case payloads for the All filter.
Reads/inputs have bounded admission. Player/permission/inventory work uses the
viewer owner; async chat lookup uses reference identity rather than invoking
CraftPlayer metadata methods. Quit, cancellation, expiry and shutdown retire input.
One layout snapshot per view prevents mixed old slots/new sizes during reloads.

## Automated and artifact verification

- Final full Gradle `test --fail-fast verifyObfuscatedJar --offline --no-daemon`:
  683 tests in 105 XML suites; **682 passed**, one optional PostgreSQL integration
  skipped, zero failures/errors. Final run took 3m30s.
- Thirty tests added since 0.2.7. Coverage includes case/status/audit pagination
  beyond twenty, empty/extreme/invalid bounds, immutable entries, SQL restart,
  exact-revision stale/replay denial, index query plan, all click shortcuts,
  double confirms, owner mismatch, permission/module/action revocation, disconnect,
  closed/loading views, shutdown, bounded read admission, input cancellation,
  duplicate async input, rejected scheduling, Unicode/URL wrapping, resized reload,
  GUI/chat/console routing, invalid configuration retention and real title parsing.
- Existing command/alias/non-OP denial, storage/crash, teleport, kit and economy
  suites also passed. This is automated coverage, not native execution of every command.
- 245 implementation classes renamed. Exact obfuscated JAR passed independent
  API consumer compilation; no source or private mapping is packaged. Production
  source/build mirror hashes matched with zero differences.

Earlier candidate Paper runs exposed literal named-gradient tags. Hex gradients,
a real MessageService rendering regression and native title assertions corrected
that before final packaging. New test-fixture assertions were corrected during
development; the failing layout assertion and earlier candidate evidence are kept
separately. Only the final hash above is counted as delivered acceptance evidence.

## Exact-artifact native evidence

All fixtures used Java 21.0.12.1, localhost protocol clients and existing OP/non-OP
identities. No OP/permission grants or punishment issuance were needed.

| Fixture | Case workflow and concurrent review | Full restart and audit | Economy regression |
|---|---|---|---|
| Paper 1.21.11 build 132; Vault 1.7.3-b131 | Passed | Passed | Passed |
| Folia 1.21.11 build 14; VaultUnlocked 2.20.1 | Passed | Passed | Passed |

Each retained synthetic case reached revision 25 with exactly 25 audit events.
Checks covered non-OP report/case denial, durable-before-ack reads, no-argument GUI,
full readers, claim review without an early save, eight rapid confirms producing
one edit, private note/evidence/appeal input, a second staff member invalidating a
review, close/reopen and all three audit pages including the original REPORT.
Full clean shutdown/restart preserved status, assignment, evidence, appeal,
revision and the complete audit. Both doctors reported HEALTHY.

Native debug showed no queued moderation writes. Its one failed operation was the
deliberately rejected stale review, not a poisoned database; that counter includes
reads/denials as well as commits. These brief timings are not capacity benchmarks.

Both fixtures also sold four diamonds once despite duplicate commands and paid
123.45 in both directions with exact balances, then restored both accounts to
1000.00. Final stopped checks found SQLite integrity `ok`, zero pending sales,
empty saved seller inventory and exact credit records for all retained COMPLETE
sales (Paper 12, Folia 14). Those totals include older fixture history, not twelve
or fourteen new sales. Vault/VaultUnlocked bridged the built-in economy here;
no external balance provider was used or certified.

No ERROR/Exception/SEVERE matches appeared in the four final server logs. Both
fixtures shut down normally; all disposable Java servers/listening ports stopped.
Source, XML, mapping, API consumer, server logs and JSONL remain private under
`private/build-20261005-cases/`; earlier candidates are separate. The
[runbook](../tools/acceptance/CASE_DESK.md) supports repetition.

## Remaining limits

GUI assignment claims yourself; assignment to another staff UUID uses the explicit
chat command. Case-to-punishment references remain manual. Closing a case does not
unpunish. No URL is fetched. Private prompts may still be logged by other plugins.
Revocation/disconnect after admission can suppress feedback without undoing an
already committed edit; inspect the audit rather than blindly replaying.
Cases remain local SQLite, not network-shared. Menu/layout permission-provider
checks are not globally atomic with external LuckPerms context changes.

This does not close Spigot fresh-generation RTP, intermediate inventory/SQL crash
boundaries, ordinary profile/legacy-API durability, maintenance/IP bans, kit command
rewards, real integrations, supervised host restart/relaunch, the complete requested
1.21.11–26.2 platform/feature matrix, rendered visuals/listened sounds or sustained
load/memory/network profiling. No new native forced-crash certification is claimed
for this artifact; earlier 0.2.7 crash evidence remains separately scoped.

See [all release gates](RELEASE_GATES.md) and [case GUI setup](CASE_GUI.md).
Passing these tests is not proof of no possible defects, backdoors or memory leaks.
Obfuscation increases reverse-engineering effort; it cannot prevent decompilation.
