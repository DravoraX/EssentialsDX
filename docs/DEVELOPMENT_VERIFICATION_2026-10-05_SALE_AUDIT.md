# 0.2.6 sale recovery audit — October 5, 2026

Status: scoped acceptance complete. Development checkpoint:
`dist/development-20261005-sale-audit/EssentialsDX-0.2.6.jar`.

## Change

`/edx storage pending [page]` lists 20 records per page and reports the complete
pending total. Startup no longer caps the recovery count at 100. Listing queries
do not load serialized inventories. `/edx storage audit <sale UUID>` shows the
latest 20 recovery actions with actor, outcome, time and audit ID.

Confirmed staff recovery writes its audit in the same SQL transaction as the
credit and sale state. Audit failure rolls back credit/state; a repeated completed
sale cannot pay twice. Rejected credits produce a durable failed transaction,
REVIEW state and CREDIT_REJECTED audit. The new table is an additive migration;
ordinary sale completion remains compatible with the existing API.

## Evidence

- Final full Gradle `test --fail-fast verifyObfuscatedJar --offline --no-daemon`:
  627 tests, 626 passed, one optional PostgreSQL integration skip, zero failures
  or errors. 100 XML suites; run took 13m27s.
- Tests include 125-record pagination, bounds, immutable result lists, exact-once
  recovery across reopening, rejected credit, injected audit-insert rollback and
  migration of an existing ledger.
- 237 implementation classes renamed. Required resources/notices retained;
  no source or mapping packaged. Independent API consumer compiled against the
  exact final obfuscated JAR. Source/build mirror had zero hash mismatches.
- JAR: 15,682,027 bytes; SHA-256
  `15881b760cd309f20752b0e4abace6334203591529b2db6c038a365f112d032a`.
- Exact final Paper 1.21.11 build 132 / Vault 1.7.3-b131 and Folia 1.21.11
  build 14 / VaultUnlocked 2.20.1 passed the synthetic staff recovery harness:
  27 pending records across two pages, invalid-page feedback, review-before-confirm,
  one eligible credit and actor audit, rejected maximum-balance credit and audited
  manual-review feedback. These bridges used the built-in economy, not an external
  economy provider. Both fixtures restored balances to 1000.00.
- Both final servers reported Doctor HEALTHY, no queued/failed operations in
  debug, and stopped cleanly. Post-stop SQL/native inventory integrity is checked
  separately: Paper nine COMPLETE sales/nine exact credits, Folia eleven/eleven,
  zero pending, balances 1000.00 and empty persisted seller inventory. Synthetic
  PREPARED/REVIEW test rows are retained as CANCELLED. No ERROR/Exception/SEVERE
  log matches in either final run.
- An earlier candidate (before the rejected-credit wording correction) also
  passed these platform checks and Purpur 1.21.11 build 2568 / Spigot 1.21.11
  build 4598 startup/doctor smoke. Those are not final-artifact feature acceptance.
- Source, mapping, XML results, exact candidates, manifests and native evidence
  are private under `private/build-20261005-sale-audit/`; `native/final/` contains
  the final-artifact runs. Earlier public checkpoints remain unchanged.

## Limits

The native harness seeds known synthetic sale rows; it does not remove native
inventory items or force crashes at inventory-save boundaries. Minecraft inventory
saves and SQL transactions remain separate. Ambiguous inventory states are manual
review only. PostgreSQL, actual external-provider interruptions, Spigot fresh
RTP, all commands/GUI actions, the full requested version matrix, rendered visuals,
audio and long-running load/memory acceptance remain open. Obfuscation raises
reverse-engineering effort; it does not make bytecode undecompilable. This is not
production certification. See [release gates](RELEASE_GATES.md).
