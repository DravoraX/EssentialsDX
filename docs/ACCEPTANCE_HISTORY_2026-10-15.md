# Historical acceptance checklist — snapshot before 0.2.14

Preserved verbatim below as historical evidence. This is not the current work queue;
see [the actionable release checklist](RELEASE_GATES.md). Checked/unchecked status
here records the state at this snapshot and does not automatically apply to later JARs.

# EssentialsDX remaining release gates

Updated October 15, 2026. This is a working checklist, not a certification.
Read the [0.2.9 reliability/upgrade guide](RELIABILITY_0_2_9.md) and the artifact's
[0.2.9 exact-artifact verification](DEVELOPMENT_VERIFICATION_2026-10-09_RELIABILITY.md)
and [0.2.10 acceptance checkpoint](DEVELOPMENT_VERIFICATION_2026-10-14_GATES.md).
The [0.2.11 reliability checkpoint](DEVELOPMENT_VERIFICATION_2026-10-15_RELIABILITY.md)
adds cold generated Spigot RTP, sale admission, native full-inventory crash and
actual PostgreSQL/restore evidence; it does not certify the unchecked gates below.
Earlier artifacts/evidence remain unchanged.
The [0.2.12 sale-recovery checkpoint](DEVELOPMENT_VERIFICATION_2026-10-15_BOUNDARIES.md)
adds audited unstarted-sale cancellation and two more native failure boundaries
on both Paper/Folia. The unchecked broad acceptance gates remain open.
The current [0.2.13 storage-admission checkpoint](DEVELOPMENT_VERIFICATION_2026-10-15_STORAGE_ADMISSION.md)
bounds administrative SQL workers and adds real non-OP LuckPerms cancellation
revocation during blocked SQLite I/O on Folia 1.21.11. This does not close every
authorization race, other native crash boundary or broader acceptance gate.
Its [native file-durability follow-up](DEVELOPMENT_VERIFICATION_2026-10-15_FILE_DURABILITY.md)
passes blocked replacement, retry and acknowledged home/nickname process-stop
recovery on all four 1.21.11 platforms, using the unchanged 0.2.13 JAR.

## Reliability

- [ ] Spigot fresh-world RTP without client timeouts. Current work: bounded main-thread
  chunk-load queue (one load per tick, 256 waiting loads). Single native generation
  and destination client chunk loading can still stall; native regression is required.
  0.2.9 defaults to pre-generated-neighborhood validation and `generate=false`.
  This mitigates fresh generation by refusing it, not by inventing a missing async
  API. Pregeneration and representative generated-world I/O acceptance are required.
  The final 0.2.9 Spigot fixture refused ungenerated candidates across all three
  dimensions without new persisted chunks; explicitly pre-generated Overworld
  travel passed. 0.2.11 fixes the lazy-handle cold-load defect and passes generated
  Overworld/Nether/End travel twice with countdowns. Representative-world I/O and
  fresh-generation acceptance remain open; synchronous disk loading can still stall.
- [x] Scoped Spigot cold **generated** three-dimension RTP on 0.2.11: FULL chunk
  neighborhoods, bounded no-generation loading, five title ticks and connected arrival.
- [x] Built-in SQL cross-server sale admission is one transaction in 0.2.11.
  Independent SQLite/PostgreSQL pools and admission process-exit tests passed.
  All shared-database nodes must upgrade; old nodes/direct SQL writers bypass it.
- [ ] Native disconnect/crash at every sale checkpoint, including full inventories,
  unusual metadata and rapid clicks. Reconcile inventory and SQL without blind replay.
  0.2.3 makes SQL credit/status completion atomic (automated crash and scoped native
  recovery checks passed). 0.2.6 adds full pending-sale pagination and an atomic
  staff recovery audit (automated and native Paper/Folia checks passed), but does
  not close the separate native inventory or external-provider crash-recovery gates.
  0.2.7 additionally passed actual Paper/Folia process force-stop/restart after
  acknowledged built-in payments/sales: no item return or transaction replay.
  That historical checkpoint did not verify intermediate inventory boundaries or
  physical power loss; do not treat it as full reconciliation.
  0.2.9 removes physical sell-menu deposits and adds native owner/receipt proof for
  reconnect completion of matching intent/checkpoint records. Scoped native crash
  checks do not close every unusual-item, manual-restore or power-loss boundary.
  0.2.10 passed full-inventory/custom-name/lore, selected-menu disconnect, stale
  selection and rapid-confirmation native checks on Folia/Purpur 1.21.11. These
  are ordinary disconnects, not every intermediate crash or mismatched restore.
  0.2.11 additionally passed actual Paper/Folia force-stop at the full/custom native
  receipt versus SQL DEBIT_INTENT boundary, exact retained-item metadata and second
  login without replay. Every other crash/restore boundary remains unchecked.
  0.2.12 also passed PREPARED intent-write failure and ITEMS_SAVED credit-write
  failure, each followed by process termination/restart and two logins, on both
  Paper/Folia. Exact native metadata/audited cancellation or one credit remained
  correct. Other boundaries, mismatched restores and physical power loss remain.
- [x] Audited cancellation of intact PREPARED reservations in 0.2.12, without item/
  money mutation: separate permission, exact action review and atomic actor audit;
  later states and live-intent races refused. Automated PostgreSQL/SQLite and
  exact-JAR Paper/Folia workflows passed. No generic uncertain-sale deletion.
- [x] Bounded storage-admin worker admission in 0.2.13: one per actor, 16 per server,
  immediate rejection without waiting workers, release on finish/failure/rejection,
  and identity-safe late cleanup. Automated concurrency/failure tests and Folia
  real-LuckPerms revocation while SQL was blocked passed, with no money/inventory
  mutation, fresh review after regrant and exactly one eventual cancellation audit.
- [x] Scoped full-inventory process-crash recovery above, on the exact 0.2.11 JAR;
  not physical power loss, independent restores or every checkpoint.
- [ ] Actual Vault/VaultUnlocked provider interruptions and recovery. Distinguish
  definite failure from uncertain acknowledgement; do not automatically retry an
  uncertain provider mutation without an idempotency contract.
  This is not required for a built-in-only deployment; it remains a gate for
  claiming compatibility with external economy providers. Vault/VaultUnlocked
  are bridges, not balance-storage plugins.
- [x] Built-in home command and reviewed-menu writes: stage, save off-thread,
  then publish/acknowledge. Bounded admission, stale-review checks and failure tests.
- [x] Built-in warp/spawn commands now share save-before-acknowledgement; tested
  on Paper/Folia 1.21.11, including separate regular and first-join spawns.
- [x] Scoped ordinary home/profile native durability on 0.2.13: Windows replacement
  denial refused home create/rapid reviewed rename/nickname without publication;
  fresh retry committed once, then actual process termination after acknowledged
  saves preserved the exact home and applied nickname across two logins on all
  four 1.21.11 platforms. Cleanups, first-join identity and saved playtime floor
  passed. Not physical power loss, every mutation/instruction boundary or a
  claim that session time after the last checkpoint is lossless.
- [x] Built-in profile actions and legacy location/migration publication: 0.2.9
  stages join/quit/nickname before file commit, batches migration and makes primitive
  legacy location writes durable/worker-only. Synchronous Player API setters reject
  before mutation; use the new asynchronous setters. Failure/order/shutdown tests
  cover these paths. This does not certify arbitrary third-party implementation APIs.
  Profile elapsed time since the last successful checkpoint remains bounded loss;
  failed unconfirmed metadata actions require a retry, and native/large-data/physical
  failure acceptance remains under the broad testing gates below.
  Historically, 0.2.4 added strict atomic replacement and refused empty initialization
  when a missing primary YAML still had a backup, without solving write-behind publication.
  0.2.5 added active-playtime checkpoints and timed retries for failed profile
  writes; 0.2.9 now stages admitted mutations, but bounded elapsed-time loss remains. Native
  Paper/Folia 1.21.11 online checks passed. The scoped 0.2.13 four-platform
  home/nickname failure/process-stop checks above now also pass; other native
  crash/failure, large-data and physical-failure acceptance remain required.

## Features

- [x] Local maintenance/IP-ban modules: committed/audited state, explicit UUID login
  allowlists, HMAC address policies, expiry, revocations, role limits and bounded
  background writes. Automated and scoped native login checks; these policies are
  not a distributed SQL/network ban service or an IP-case/history GUI integration.
- [x] `/tpaauto`, opt-in and permission checked at action time; preserve request
  identity and protect against replacement/direction surprises. Unit tests and
  Paper/Folia 1.21.11 native checks passed; full matrix acceptance remains below.
- [x] Persistent walk/fly speeds: independent SQL commits, configurable caps,
  reset, base/others permissions and cached owner-thread join restoration.
  Automated abrupt-exit/failure/revocation tests and exact-artifact write/restart
  checks passed on Folia/Paper/Purpur/Spigot 1.21.11. 0.2.10 also passed real
  contextual LuckPerms and revocation-during-save checks on Folia 1.21.11;
  the broader version matrix and sustained load remain acceptance gates below.
- [x] `/clearhistory` as an audited visibility operation, not silent audit deletion:
  exact reviewed inactive IDs, explicit permissions/rank protection, durable audit,
  stale/replay rejection and authorized full-history GUI. Automated and native
  Paper/Folia 1.21.11 checks passed; broader matrix acceptance remains below.
- [x] Trusted kit command rewards: owner root allowlists, receive/action checks,
  grant-linked durable ordered reservations, PENDING resume and uncertain REVIEW.
  No blind retry/exactly-once promise for arbitrary downstream commands. Automated
  and scoped native dispatch/reconnect checks; Folia safety also depends on each
  owner-allowlisted command's own scheduler implementation.
- [x] Moderation case GUI: Open/Closed/All pages, full text/audit readers,
  claim-self/note/evidence/appeal/close/reopen reviews, exact-revision confirmations,
  permission checks and reload-safe layouts. Automated and exact-artifact native
  Paper/Folia 1.21.11 workflow/full-restart checks passed. Assignment to another
  UUID and case-to-punishment linking remain explicit/manual; see [GUI limits](CASE_GUI.md).
- [x] Durable moderation Discord outbox: notice/audit transaction, bounded retention,
  persisted backoff/retries, secret redaction and documented duplicate-delivery risk.
  Automated SQL/crash/mock-HTTP verification passed. Real-channel acceptance remains
  under external integrations below; public chat/presence is intentionally ephemeral.

## Acceptance

- [ ] Full requested Folia/Paper/Purpur/Spigot 1.21.11–26.2 matrix on the final artifact.
- [x] Scoped real contextual LuckPerms changes during cross-player utility actions
  across Folia regions: 0.2.10, LuckPerms 5.5.87, world context, thirteen queued
  revocations and revocation during speed I/O. State/storage assertions and restored
  grants passed. This is not atomic authorization with later provider changes.
- [ ] Broader permission-provider/role and post-authorization race acceptance,
  including every moderation/staff action and other server/version combinations.
- [x] Actual built-in PostgreSQL ledger concurrency and tested separate-database
  backup/restore on 0.2.11: two pools, exact payloads, payments/completion/admission.
- [ ] Broader actual external integrations/live Discord and native PostgreSQL
  deployment/network-interruption acceptance on the final artifact.
- [ ] Command-by-command and GUI-action-by-action success/denial/failure coverage.
  Final 0.2.10 Folia/Purpur passed living-account default-denial checks for all
  117 commands and 17 aliases, ordinary/namespaced forms, no unauthorized GUI.
  Denial-only coverage does not close success, subpermission and failure recovery.
- [ ] Actual host-supervised restart/relaunch, including the user's Pterodactyl setup.
- [ ] Rendered Minecraft-client visual inspection and listened audio checks.
- [ ] Sustained multiplayer and forced-failure runs with memory/queue/chunk baselines.
  0.2.10 passed a five-minute, four-separated-region balance/pay/heal workload
  (596 commands) while a fifth client checked denials. A partial-window JFR is
  retained. This is short functional coverage, not long-duration leak acceptance.
  0.2.11 passed a ten-minute, four-region 1,192-command workload on both workers,
  with full-window whole-JVM JFR and zero queued work/retained chunks afterward.
  All four local fixtures stopped cleanly; 24/24 database integrity and foreign-key
  checks passed. Longer representative runs and additional failure schedules remain.
- [ ] Repeatable representative network-capacity profiling; publish workload/hardware,
  not an unsupported universal player-count claim.

Do not remove deliberate Folia restrictions merely to claim feature parity. Do not
replace failing acceptance with a longer client timeout and call that a performance fix.
Keep old artifacts/evidence separate whenever production code changes.
