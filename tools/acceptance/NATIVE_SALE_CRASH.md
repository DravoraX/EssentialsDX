# Disposable native acknowledged-sale crash check

`native-sale-crash.cjs` is test-only. It is never packaged in EssentialsDX.
It accepts only the existing fixed localhost Paper/Folia 1.21.11 fixtures under
`C:/Users/ZenBook/.codex/tmp/edx-native-20260915`, with the exact candidate installed.
Do not point it at production, share offline-mode fixtures externally or reuse
real player identities/data. Minecraft EULA acceptance is required before starting.

Prerequisites: Node with `node:sqlite`, protocol/NBT dependencies selected by
`EDX_CLIENT_DEPENDENCIES`, existing disposable OP identities DXRegion2/3, and their
built-in balances both 1000.00. The arm stage clears DXRegion2's test inventory,
gives four diamonds, pays 123.45 to DXRegion3 and sells those diamonds for 400.00.
It records the exact transaction IDs and acknowledged balances in a new manifest.
An existing manifest is never overwritten.

1. Start only the chosen disposable server; wait for its `Done` log, and verify
   that its installed JAR hash matches the candidate. Use a private localhost bind.
2. Run `node tools/acceptance/native-sale-crash.cjs arm paper` (or `folia`).
   Wait for `CRASH_READY`. Leave this protocol client connected.
3. Identify the Java process from this fixture's listener (Paper 25579/Folia
   25580), verify its recorded PID and launched command/working directory, then
   force-stop only that identified process. Do not use an all-Java kill command.
   The harness does not stop any process itself. Preserve server logs before restart.
4. With the fixture stopped, run the `checkpoint` stage. It checks SQL integrity,
   exact credits/payment, no unresolved sale, and empty saved native inventory.
5. Restart the same fixture/data with the same JAR; wait for `Done`. Run `verify`.
   It checks login did not replay transactions or restore sold items, then returns
   the payment and removes the sale proceeds to restore both balances to 1000.00.
6. Inspect doctor/debug, stop cleanly, preserve logs and run the separate read-only
   `tools/verification/native-economy-state.cjs` post-stop checks.

Do not blindly rerun an interrupted test: inspect the manifest, SQL and inventory
first. Keep failed evidence. All three stages produce JSONL under the private
candidate evidence directory. Treat the intended socket reset and forced Java
exit as expected only after `CRASH_READY`; failures at other points are failures.

This test covers a process crash **after acknowledged sale/payment**, not physical
power loss, every DEBIT_INTENT/ITEMS_SAVED boundary, GUI-deposit reconciliation,
custom/full inventories, or uncertain external economy providers. The time between
acknowledgement and force-stop is observable in the JSONL; do not describe it as
an instantaneous boundary fault. A passing result does not close the complete
sale-crash release gate.
