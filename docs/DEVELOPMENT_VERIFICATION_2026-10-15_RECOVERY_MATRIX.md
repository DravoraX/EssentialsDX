# 0.2.14 native sale-recovery matrix — October 15, 2026

Verification follow-up on the **unchanged** public 0.2.14 JAR, not a new plugin
version or production-code change. The nine-case native matrix passed on all four
named 1.21.11 platforms; the full follow-up suite passed 772 tests.

Artifact: `EssentialsDX-0.2.14.jar`, metadata `0.2.14-SNAPSHOT`, 15,776,735 bytes.
SHA-256: `fc8eda6591127c45a43d131b3917ba64a970360c0fc87b406fa23ff3e86cf2cc`.
Private evidence: `private/acceptance-20261015-recovery-matrix`.
Harness and exact safety boundaries: [native matrix instructions](../tools/acceptance/NATIVE_RECOVERY_MATRIX.md).

## Four-platform native results — passed

Java 21.0.12.1; built-in SQLite economy. Fixed private loopback fixtures only.

| Exact 1.21.11 platform | Nine-case result | Unique evidence run |
|---|---|---|
| Folia build 14 | Passed | `folia-83cac88adca8` |
| Paper build 132 | Passed | `paper-0e870bd5373c` |
| Spigot 4598-Spigot-56165ca-d74c5d8 | Passed | `spigot-15e291f47f4d` |
| Purpur build 2568 | Passed | `purpur-cf87d82ef754` |

**36 native scenarios passed**, including four verified process interruptions and
four real pre-removal disconnects. Each restart used the same frozen artifact.
The independent read-only checker passed each run's archived before/after SQLite
databases and native player files. It reconstructs the disconnect player's original
full inventory hash by adding back only the known four plain diamonds, proving
the successful retry retained every other item/metadata byte represented by NBT.
It verifies exactly two new successful credits per run (recovery and fresh retry),
no original-sale credit after disconnect, unchanged old accounts/credits/sales and
unchanged staff audits. These two credits are test results, not permanent fixture
balance changes: the isolated economy baseline is restored afterward.

After cleanup, **24/24 live-fixture SQLite integrity/foreign-key checks passed**,
with no pending sales, temporary failure trigger or installed/remapped test helper.
The original two economy accounts remain 1000.00 on each platform and the original
seller's saved inventory is empty. The historical completed-credit counts remain
25 Paper, 28 Folia, 4 Spigot and 10 Purpur; those are old fixture records, not the
number of newly tested cases. All four final Java processes exited cleanly.

Evidence summaries: `independent-and-restored-checks.jsonl`, each unique run's
`events.jsonl`, `final-native-assertions.json`, `crash-proof.json`, raw server logs,
before/after SQL snapshots and native player snapshots. Failed runs stay separate.
This closes **L2's finite named recovery matrix**, not the unrelated coverage,
version/load or host/client workstreams.

## Finite recovery decisions

The seven negative receipt cases begin from explicitly seeded SQL recovery rows
and **real native player checkpoints**, not claims of seven organically occurring
crashes. Fresh non-OP disposable accounts receive only the temporary sell grant.
The test helper checks entity ownership on Folia and main-thread ownership on the
other platforms. No public plugin implementation, scheduler or permission check
is replaced. The helper is separate and must never ship with EssentialsDX.

Each negative case logs in twice and retains its exact balance, native receipt,
full 36-stack inventory and custom name/lore metadata. No recovery credit appears.
Five pending-owner cases also attempt a new sale, which must refuse without
overwriting the receipt or adding a new sale. A wrong-owner receipt must credit
neither the joining player nor the actual recorded owner. Staff-held and cancelled
records remain held/cancelled; PREPARED is not treated as a post-debit checkpoint.

| Recovery condition | Expected result |
|---|---|
| No receipt + DEBIT_INTENT | Manual review; no guessed debit/credit. |
| Malformed receipt | Ignore invalid UUID; do not release durable admission. |
| Unknown receipt | Ignore unknown ID; preserve the owner's unresolved sale. |
| Receipt belongs to another owner | Neither account credited; original record unchanged. |
| Matching receipt + REVIEW | Staff hold remains authoritative. |
| Matching receipt + CANCELLED | Do not resurrect the sale. |
| Matching receipt + PREPARED | Do not invent a durable debit intent. |
| Real disconnect before deferred item removal | Cancel untouched sale; retain all items; allow a fresh sale exactly once. |
| Recovery credit failure then process interruption | Retain checkpoint and zero credits; same-artifact restart completes once. |

## Native disconnect and process interruption

The disconnect helper invokes the real Bukkit PluginCommand with its ordinary
permission and executor checks, then holds that player's owner frame for at most
three seconds while the production SQL worker commits DEBIT_INTENT. It kicks the
native player before the deferred inventory callback can run. This intentional
test-only pause is not part of the public JAR and is not a performance benchmark.
The harness requires the real intent log, CANCELLED state, no credit, unchanged
36-stack native inventory and a successful fresh four-diamond sale with one credit.

For interrupted recovery, the native player snapshot contains the matching receipt
and 35 retained stacks. A SQL trigger restricted to that exact recovery ID rejects
the credit insert. Two logins must produce the production recovery-failure warning,
leave ITEMS_SAVED and retain balance 1000.00 with no credit. A fresh proof contains
the native inventory hash/receipt, exact artifact and PID. The crash helper checks
the loopback listener, Java command and hash before stopping only that process.

With the process stopped, native/SQL state is checked again and the temporary
trigger is removed. The same JAR/data restart must produce one successful 400.00
credit, balance 1400.00, unchanged native inventory/receipt and no replay on a
second login. The original staff audit must remain unchanged: automatic recovery
is not fabricated staff review. This tests interruption **after a failed credit
attempt**, not a forced kill at every SQL instruction or physical power loss.

## Automated additions

Nine new tests passed in the focused recovery suite: four ineligible states,
three unproven receipts, 192 ignored receipts across three rounds of the 64-slot
admission budget, and SQL-credit failure followed by a fresh exactly-once retry.
They also assert no recovery inventory reads, repeated debits or native saves.
The four-platform native results are recorded above. Full-suite follow-up is
complete: **772 tests across 118 XML suites**, zero failures/errors/skips, including
the actual PostgreSQL 18.6 independent-pool concurrency/admission/replay test.
The canonical source/resources/build/wrapper/notice inputs match the build mirror
exactly (347 files). The full run completed in 4m 1s on the shared laptop; that
duration is not a plugin capacity benchmark.

Obfuscation verification passed with 261 renamed implementation classes and
preserved resources/notices. The public JAR's size/hash/metadata are unchanged;
no source, mapping, test helper, database, JFR or duplicate ZIP entry is packaged.
All 60 bundled YAMLs retain their comment headers. No new version, production
code, configuration key, schema, command, permission or migration was necessary.
Full output and 118 XML reports are retained privately alongside the focused run.

All four disposable Minecraft servers and PostgreSQL are stopped. Loopback ports
25579, 25580, 25583, 25584 and 55439 are closed. Temporary helper/remapped JARs and
their data folders were moved recoverably into each run's private evidence;
before/after databases and every failed attempt remain available for inspection.

## Harness failures are retained, not relabeled as passes

- Initial preflight expected uppercase DIAMOND, while the real native serializer
  emits `minecraft:diamond`; the validation now accepts that actual material ID.
  No native run or synthetic SQL mutation occurred before the restored baseline.
- First native run passed seven negative cases, but its disconnect gate used
  `Player.performCommand`, whose Brigadier path can defer execution until the
  current command returns. No sale intent was created. The helper now calls the
  actual Bukkit PluginCommand directly; production behavior is unchanged.
- A subsequent run passed the native disconnect and reached the recovery proof,
  but the Windows PowerShell child lacked Get-FileHash in its inherited module
  environment. It refused to kill anything, stopped cleanly and restored its
  SQL baseline. The harness now uses the available PowerShell runtime and verifies
  every required safety cmdlet before making test changes.

All failed evidence, original/post-test SQL files and removed helper JARs remain
private. A failed assertion is never silently skipped or recorded as a pass.

## Scope retained

This record does not certify independent inventory/economy restores, arbitrary
external balance providers, every physical crash instant, the complete requested
version/command/GUI matrix, long-duration capacity or rendered visuals/audio.
The user selected built-in economy and local testing. Existing platform/Folia
restrictions and host/client acceptance remain in the [release checklist](RELEASE_GATES.md).
