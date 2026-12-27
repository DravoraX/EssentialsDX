# EssentialsDX hardening status

Current verification (September 8): **170 automated tests passed, zero failures/errors/skips**, including a real PostgreSQL integration test. Shaded/source/Javadoc JARs and coverage reporting built successfully with a forced, uncached run.
See [AUDIT_REPORT.md](AUDIT_REPORT.md) for the current artifact, fixes, runtime evidence, per-area scores and release gates. [ENGINEERING_REPORT.md](ENGINEERING_REPORT.md) preserves the September 4 baseline.

Implemented across the hardening passes:

- Target-specific permissions and punishment action/role policy.
- Strict reviewed reloads, verified backups, stale review rejection and restart-only settings.
- Owner setup GUI with reviewed drafts and separately reviewed, new-group-only LuckPerms templates.
- Optional SQLite/PostgreSQL built-in economy, exact transactions, verified migration and sale recovery records.
- Shutdown/storage guards, measured diagnostics and accurately labeled JVM memory.
- Evidence requirements, escalation review, appeal UUIDs, protected staff and audited revocations.
- Regression tests for sale races/disconnects/permission changes, corrupt data, stale configs and menu formatting.
- Monotonic teleport cancellation/replacement, reviewed TPA identity, bounded/coalesced RTP and shutdown rejection cleanup.
- Bounded money parsing, UUID-preserving Vault accounts, off-thread name lookups and safer staff/audit privacy.
- Indexed moderation hot paths, location/setup race fixes, distinct resized-menu controls and Spigot loom/legacy-material compatibility repairs.

Historical September 4 live evidence includes Paper 1.21.11 SQLite sales/persistence, role/other-player permission denial and grants,
owner setup/save, reload confirmation, reviewed punishment history and PostgreSQL backup restoration.
Two five-minute Folia 1.21.11 four-client soaks completed 1,192 commands with matching replies and conserved
balances; both region worker threads were observed in the second run, with a local JFR profile. Folia SQL sale
checkpointing and balance persistence also passed. See [LOAD_TESTING.md](LOAD_TESTING.md) for exact measured results.
Paper 26.2 and Folia 26.1.2 passed startup/diagnostic/shutdown smoke checks with Java 25.

Still required before claiming the user's entire specification:

- Full Folia feature parity, comprehensive Spigot/CraftBukkit/intermediate-version testing and released 26.3 testing.
- Production-scale multi-region profiling, sustained leak checks, network/power-loss injection and broader GUI/item tests.
- Shared SQL moderation/homes/profiles, more requested integration adapters, packet-level protection and durable item returns.
- Real rendered-client visual/audio QA and fully externalized wizard/recovery text.

SQL controls built-in balances/transaction/sale data only. Native inventory checkpoints and legacy Vault contracts
have unavoidable synchronous boundaries; uncertain sales require manual review. Read [STORAGE_RECOVERY.md](STORAGE_RECOVERY.md)
before choosing SQL or recovering a sale. Nothing in this checklist is a zero-bug or full-compatibility guarantee.
