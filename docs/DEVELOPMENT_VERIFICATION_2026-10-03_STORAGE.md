# 0.2.4 YAML recovery safeguards — October 3, 2026

Status: scoped verification complete. Packaged development checkpoint:
`dist/development-20261003-storage/EssentialsDX-0.2.4.jar`.

## Changes

- Validate incoming YAML before touching either snapshot.
- Require atomic file replacement; no non-atomic fallback.
- Reject non-regular primary storage instead of interpreting it as empty.
- Refuse initialization when a primary is absent but its `.bak` survives.
- Route profile/location/legacy economy loads and empty economy imports through
  the shared checks. A populated SQL economy does not reimport legacy YAML.
- Resolve diagnostic metrics before writing, avoiding a late metric error after
  mutation has already succeeded.

## Verification

- Initial focused run: three new tests failed because they used an unregistered
  metric name. Corrected the tests to use `profiles-save`.
- Corrected focused run: 18 tests passed (shared YAML, locations and profiles).
- Full regression/obfuscated build: PASS, 612 tests / 611 passed / one optional
  PostgreSQL skip / zero failures or errors. 233 implementation classes renamed;
  resources/notices preserved and source/mapping exclusion verified.
- Independent public-API consumer compiled against the exact obfuscated JAR.
- Source/build-mirror hash comparison: zero mismatches.
- Candidate SHA-256: `68b1bc63e68447d02044714c21fc9111e4c8fa9823e980b9b6471541040a9848`.
  Size: 15,673,050 bytes. Private evidence: `private/build-20261003-storage/`.
- Folia 1.21.11 build 14, Java 21, VaultUnlocked 2.20.1: PASS for native home
  commands/reviewed GUI actions, warp/regular-spawn/first-spawn persistence,
  duplicate-sale suppression and exact decimal payments in both directions.
  Doctor HEALTHY. Post-stop SQL integrity `ok`, nine completed sale rows matched
  exactly nine credits, no pending sales, both fixture balances restored to
  1000.00 and native seller inventory empty. Eight measured profile saves had
  zero failures and zero queued writes at diagnostics. Clean shutdown; no
  ERROR/Exception matches in the captured log. This is not a sustained load test.
- Paper 1.21.11 build 132, Java 21, original Vault 1.7.3-b131: the same three
  native test groups PASS. Doctor HEALTHY. Post-stop SQL integrity `ok`, seven
  completed sales matched seven credits, no pending sales, fixture balances
  1000.00 and native seller inventory empty. Eight measured profile saves had
  zero failures/queued writes. Clean shutdown; no ERROR/Exception log matches.
- Both disposable servers stopped. Only built-in economy was exercised; these
  checks do not certify a separate external economy provider.

## Scope limits

These are fail-closed snapshot safeguards, not a complete durability redesign.
Ordinary profiles and legacy location APIs still have a write-behind window.
Inventory/SQL crash reconciliation, actual external providers, physical power
loss, large-data performance, the full platform/version matrix and other
unresolved release gates are not certified by this work. No automatic rollback
to potentially stale backups has been introduced.

The workspace moved to `C:/Users/ZenBook/Documents/Development/EssentialsDX`.
Old artifacts and evidence remain unchanged.
