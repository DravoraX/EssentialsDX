# EssentialsDX 0.2.3 sale-completion hardening — October 2, 2026

Scoped verification completed October 2. This is a development checkpoint, not a
full production certification. The tested 0.2.2 checkpoint remains unchanged.

## Reliability change

Previously SQL sales committed their balance credit and completion status in
separate transactions. Original transaction IDs prevented duplicate credit, but a
crash could leave an already-paid sale in `ITEMS_SAVED`, requiring reconciliation.
Normal completion and reviewed administrator recovery now share one transaction
for balance, replay record and final `COMPLETE`/`REVIEW` status. Concurrent completion
locks the sale row on PostgreSQL and uses SQLite's immediate transaction boundary.

The stored player identity and exact amount are authoritative. Completion does not
read a live player's name on the SQL worker or load the serialized item payload.
Existing credited `ITEMS_SAVED` rows finish without another deposit. Existing
rejected results remain rejected; a larger balance limit does not replay them.
Unknown, cancelled and uncertain-inventory states fail closed. State-only completion
is refused, and inconsistent completed records require manual review.

No schema migration or automatic startup credit replay was added. Minecraft's
inventory checkpoint and SQL remain separate; this does not close the native
crash-at-every-sale-checkpoint or external-provider recovery gates.

## Verification

- First focused run: 31 tests passed, including six child-JVM abrupt-exit stages.
  The real completion SQL invokes a test-only SQLite function to terminate the
  child after its balance/status changes but before commit. Reopening shows neither
  committed credit nor completion; confirmed recovery credits exactly once.
- Other stages: PREPARED, DEBIT_INTENT, ITEMS_SAVED, legacy separate credit and
  committed completion. Unknown inventory outcomes are never automatically credited.
- Added three further regressions after that focused snapshot: disconnect after
  native save, malformed legacy completion and preserved legacy rejected credit.
- Full suite: **602 tests, 601 passed, one optional PostgreSQL skip, zero failures
  or errors**. Build/obfuscation verification succeeded in 5m31s: 233 renamed
  classes, preserved resources/notices and no packaged sources/recovery mapping.
  All 299 source/resource/test files match the build mirror. Independent public API
  consumer compilation against the exact obfuscated artifact and Spigot API passed.
- The optional real PostgreSQL test now includes cross-pool sale completion; no
  local PostgreSQL fixture was found in this pass. Its skip is not a PostgreSQL pass.
- The synthetic recovery-command harness seeds
  labelled records only into stopped disposable fixtures, tests reviewed recovery
  and uncertain-state/replay denial, restores the test balance, and retains the
  untouched synthetic intent as CANCELLED afterward. This is not evidence that a
  real Minecraft inventory survived a forced crash.

Packaged `EssentialsDX-0.2.3.jar`: 15,673,095 bytes; internal `0.2.3-SNAPSHOT`.
SHA-256: `79750e6e46030ff44b1151b4a6255779c356308ac887b4f85ee5993f11044e96`.
Private source, mapping, build logs, tests and native evidence are retained under
`private/build-20261002-sales/`; do not distribute that private source/evidence tree.

Test crash functions, SQL triggers and reflective pool access live only in test
sources, not in production. No runtime crash command or hidden control was added.

## Native acceptance

Paper 1.21.11 build 132 / Java 21.0.12.1 / original Vault 1.7.3-b131:

- Independent classic Vault consumer passed UUID account/decimal deposit/withdraw,
  invalid-amount rejection, bank denial and world overload with the built-in provider.
- Ordinary four-diamond sale credited 400.00 once under duplicate commands; exact
  123.45 payments in both directions passed and restored both test balances to 1000.00.
- Synthetic recovery checked uncertain-intent rejection, review preview, confirmed
  credit, repeated-completion rejection and durable transaction/status visibility.
  The initial Paper harness label `review-required` refers to the preview flow;
  explicit confirm-before-preview denial was added afterward for the Folia run.
- Clean stop: SQLite integrity OK; six completed sales had matching successful
  deposit records with exact amounts/identities, one known synthetic untouched
  intent was retained as CANCELLED, zero pending sales and saved seller inventory
  empty. Moderation regression integrity/audit checks also passed. Doctor HEALTHY;
  no ERROR/Exception/thread-ownership matches in this run's server log.

Folia 1.21.11 build 14 / Java 21.0.12.1 / VaultUnlocked 2.20.1 / two region workers:

- The same independent classic Vault probe, ordinary sales/duplicate-command and
  decimal-payment checks passed against EssentialsDX's built-in balances.
- Synthetic recovery also explicitly tried confirmation without first reviewing;
  it was refused. Reviewed recovery credited once; subsequent replay and uncertain
  inventory intent were refused. Both test balances were restored to 1000.00.
- Clean stop: SQLite integrity OK, eight completed sales with matching successful
  exact-amount deposit records, one retained synthetic CANCELLED record, zero pending
  sales and empty saved seller inventory. Moderation audit regression checks passed.
  Doctor HEALTHY; no ERROR/Exception/thread-ownership matches in the server log.

Startup warnings about two pending sales were expected from the synthetic fixtures.
They were not silently discarded by startup. The known untouched synthetic intents
were cancelled only after the denial tests and clean shutdown; their records remain.
The disposable servers are stopped, and probe JARs were moved to private evidence.

Distribution: `dist/development-20261002-sales/EssentialsDX-0.2.3.jar`, a byte-for-byte
copy of the tested obfuscated candidate. Source/mapping/test helpers are not shipped.
Earlier 0.2.2 travel/GUI acceptance belongs to its own artifact and is not silently
counted as an exhaustive 0.2.3 feature test. Actual third-party balance-provider,
PostgreSQL, native inventory-crash matrix, Spigot generation and profile durability
remain open. These runs do not establish large-network throughput or zero leaks.

See [storage semantics](STORAGE_RECOVERY.md) and [remaining gates](RELEASE_GATES.md).
