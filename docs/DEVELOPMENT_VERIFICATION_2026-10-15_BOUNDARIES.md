# 0.2.12 sale-recovery verification — October 15, 2026

Development checkpoint; not universal production certification. The public 0.2.11
artifact and its evidence stay unchanged. Native acceptance below is scoped to
Minecraft 1.21.11 and the exact candidate, not every requested version/feature.

## Exact artifact

`EssentialsDX-0.2.12.jar`, metadata `0.2.12-SNAPSHOT`, 15,773,040 bytes.
SHA-256: `96a9f1f606c53581211f452052f0507006ecc312efcb8fba83f4512947066c0f`.
117 canonical commands, 201 declared permissions, 27 modules, 60 bundled YAMLs.
Source/build evidence: `private/build-20261015-boundaries`.
Native proof/manifests/logs/backups: `private/acceptance-20261015-boundaries`.
Final full suite: **736 passed**, zero failures/errors/skips, 115 XML suites;
actual PostgreSQL was enabled, not skipped. Obfuscation verification passed with
259 implementation classes renamed; independent final-JAR API consumer compiled
without source/build classes on its classpath.

## Added: reviewed, audited cancellation of unstarted reservations

Previously an interrupted PREPARED reservation could block subsequent sales, while
staff recovery only supported crediting an eligible ITEMS_SAVED record. The new
`/edx storage cancel <UUID>` preview followed by `... confirm` within 60 seconds
cancels **only PREPARED**, the state before durable debit intent/inventory mutation.

- Extra `essentialsdx.admin.storage.cancel` permission, default op. The base storage
  permission alone does not grant it; the trusted admin wildcard does.
- Permission checks run on the sender owner, including immediately before commit.
- Reviews are bounded, expire and bind the exact actor/action/sale. A cancellation
  preview cannot authorize credit recovery or vice versa.
- A database row lock/conditional transition rejects a race with live debit intent.
- A contradictory transaction at the same identity blocks cancellation.
- CANCELLED and the actor UUID/name/date/outcome audit commit in one transaction.
  Audit-write failure rolls back the state change. Repeated ledger cancellation
  cannot produce money, remove payloads or add duplicate cancellation audits.
- Every later state is refused: this is not a generic delete, refund or override.

This relies on intact sale protocol history. Independently restored/edited native
inventory and SQL backups still need manual investigation, not blind cancellation.
Do not delete unresolved sale/admission/audit rows to bypass the recovery workflow.

Five new ledger tests cover persistence, retry, contradiction, post-intent refusal
and 24 independent-pool intent/cancellation races. Eight command tests cover
confirmation, actor capture, preview/action isolation, stale-state refusal and
permission revocation. The existing actual PostgreSQL test now checks cross-pool
cancellation, replay and exact audit payload as well as payments/sale admission.

## Native failure-boundary method

Loopback-only disposable Paper build132 with Vault1.7.3-b131 and Folia build14 with
VaultUnlocked2.20.1, Java21.0.12.1. Built-in SQLite economy, no external provider.
Separate private test tooling installs narrow **test-only SQLite triggers**, not
production hooks/addons. The prepared inventory has 36 slots: four named/lore
diamonds, four ordinary diamonds and 2,176 unpriced barriers. A baseline logout
persists the exact native metadata before the GUI selects only the ordinary stack.

- `intent-abort`: reject the DEBIT_INTENT update. PREPARED persists, all36 slots
  remain native and balance stays1000, without a credit. Require the actual failure
  message before producing proof; do not race an ordinary transient PREPARED state.
- `credit-abort`: reject the sale-credit INSERT after ITEMS_SAVED. Native receipt
  and35 retained stacks exist; SQL credit/balance mutations roll back to1000.

A watcher accepts only fresh proof/hash and the exact loopback Java listener PID,
then terminates that disposable process. Before restart the offline checkpoint
validates native/SQL state and removes the temporary trigger. The same JAR restarts.
Verification reconnects twice, checks exact item metadata/no replay, then uses the
real reviewed cancellation/new sale or positive-receipt credit path. Cleanup
restores empty test inventory and1000 balance; it never resets unrelated players.
Intent-abort cancellation retains its original payload and exact staff audit.

These tests cover the named failure boundaries, not physical power loss, every
instruction boundary or independently restored inventory/SQL backups. Expected
injected storage error logs and ECONNRESET are not concealed as zero-error runs.

## Preliminary attempts retained separately

The earlier c05fbe8b… candidate is archived as
`EssentialsDX-0.2.12-before-admin-parent-fix.jar`, never publicly packaged. Its
Folia credit-abort/reconnect passed. Its Paper cancellation succeeded but the
harness compared a Node SQLite null-prototype row against a plain JS object and
failed. Explicit resume-cleanup verified the committed audit and subsequent sale;
that cleanup is **not** relabeled as a passing fresh test. The assertion now
normalizes rows and the final candidate cases were repeated under new run IDs.

The first full suite failed one permission-guide assertion because the separate
build mirror still held the old guide. Canonical documentation already contained
the node; the correct guide was copied and failed XML retained. The admin wildcard
was also updated and its test strengthened to include nested administrative nodes.
The final suite passed after those checks; failed attempts stay archived separately.

## Exact-artifact native boundary results — passed

Both scenarios passed on **both** Paper/Folia with the final 96a9f1f6… JAR.

| Platform / scenario | Sale reference | Native proof / process termination (Unix ms) |
|---|---|---|
| Paper / unstarted intent failure | `cf2464e2-3484-41db-bfcd-c332f9c0421f` | 1792049673895 / 1792049674593 |
| Folia / saved-items credit failure | `9a577a2f-95fb-4d5a-8bf9-85858ad7fcb1` | 1792049675234 / 1792049675821 |
| Paper / saved-items credit failure | `82f27236-b505-44ff-8b27-bec4744d086b` | 1792049954863 / 1792049955594 |
| Folia / unstarted intent failure | `a3bfa508-9978-4e83-87d9-eeba1f7e2c45` | 1792049955969 / 1792049956609 |

The unstarted cases kept all 36 original native stacks, received no blind credit
on either login, then retained one exact cancellation audit after real preview/
confirmation. A subsequent real hand sale succeeded, proving admission was no
longer stuck. The saved-items cases retained 35 exact custom/unpriced stacks,
reconciled one 400 credit on reconnect and did not replay on the second login.
All four verifications exited 0 after restoring empty inventory and balance 1000.
These are process interruptions after a **confirmed injected SQL failure**, not
claims of catching every arbitrary machine-instruction boundary or physical power loss.

## Four-platform regressions and cleanup — passed

The final JAR passed built-in sale/duplicate protection and exact payments both
directions, six native workstation screens, and home save/travel/delete on Paper,
Folia, Spigot and Purpur 1.21.11. No companion test addon was installed. All four
server processes stopped cleanly with exit 0 after native world/player saves.
The disposable PostgreSQL cluster also stopped cleanly; all five loopback test
listeners are closed. Old JARs and pre-test player/plugin data are retained privately.

Read-only verification passed **24/24 SQLite integrity and foreign-key checks**;
no temporary SQL failure trigger remains. All four ledgers have zero pending
sales, saved test seller/recipient balances 1000 and empty native seller inventory.
Historical completed sales each match an exact deposit transaction: Paper 23,
Folia 26, Spigot 2, Purpur 8. Those include earlier retained fixture history, not
counts of this checkpoint's new tests.

Final doctor/debug snapshots showed zero active async work, active teleports,
retained teleport chunks, pending TPA and queued writes. Spigot/Purpur intentionally
retain the example moderation salt warning: owners must configure a private value
before production. Shared-laptop session profile-save maxima included 410.22 ms
Paper, 350.81 ms Folia, 283.03 ms Spigot and 1042.12 ms Purpur. They are off-thread
storage observations, not hidden or treated as proof of large-data capacity.
Whole-JVM heap values are labeled as such, never plugin-only memory. No new
long-duration profiling, rendered-client visual or listened-audio pass is claimed.

## Packaging and reproducibility

All 340 canonical source/test/resource/build inputs matched the build mirror.
The public hash/size/version/Folia metadata and all required notices were checked;
all 60 YAML files retain their EssentialsDX banner. No source, mapping, test-addon
classes, private evidence or database/dump/JFR is packaged. All 82 checked local
links in the updated guides/release notes resolve. The 0.2.11 public JAR hash is
unchanged; earlier and failed same-version test candidates are archived privately.
The dated source/build/docs/tools snapshot accompanies private build evidence.

## Still open

Full requested 1.21.11–26.2 platform/command/GUI matrix, other native crash/restore
boundaries, representative Spigot I/O/fresh generation, broader real provider/staff
races, live integrations/Discord, actual Pterodactyl relaunch, rendered visuals,
listened audio and long-duration memory/capacity acceptance. Earlier 0.2.11 JFR,
Spigot and backup/restore results remain separately scoped, not silently transferred.
See [remaining gates](RELEASE_GATES.md). No zero-leak/no-possible-defect guarantee.
