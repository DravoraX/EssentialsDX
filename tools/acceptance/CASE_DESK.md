# Disposable case-desk acceptance

Never run this against production. `case-desk.cjs` accepts only the retained
loopback Paper/Folia ports 25579/25580 and their explicit local database paths.
The servers are offline-authenticated test fixtures bound to localhost, not a
deployment recommendation. Use Java 21 and the exact candidate JAR.

Prerequisites: fixtures ready (`Done` plus EssentialsDX version), existing OP
`DXAudit`/`DXRegion1`, existing ordinary `DXNoPerm`, known `DXRegion3`, moderation
and cases enabled, case-menu defaults, healthy configured test salt, report
cooldown elapsed. This harness never grants OP, grants permissions, issues
punishments or erases audit records. Keep one heavyweight JVM running at a time.

Set `EDX_CLIENT_DEPENDENCIES` to the disposable client's `node_modules`, then run:

```powershell
& 'C:/Program Files/nodejs/node.exe' 'tools/acceptance/case-desk.cjs' 25579
```

The flow retains one synthetic report plus 24 audited revisions. It verifies
normal-player denial, durable-before-ack report/edit reads, browser/detail/text
packets, assignment confirmation, rapid duplicate confirmation, private prompts,
two-staff stale review rejection, close/reopen, all three audit pages including
the original REPORT event, doctor/debug and SQLite integrity. Titles must contain
no unresolved gradient markup. Record the PASS case UUID.

Stop and restart the fixture normally, then verify the same ID:

```powershell
& 'C:/Program Files/nodejs/node.exe' 'tools/acceptance/case-desk.cjs' 25579 verify CASE_UUID
```

Use 25580 for Folia. Verification asserts exact revision 25, 25 audit events,
retained evidence/appeal/status and all audit pages after a full restart. Stop the
server normally when finished. JSONL stays under
`private/build-20261005-cases/native`; archive server logs before restarting.
The initial pre-gradient-fix candidate is separate and must not be mistaken for
the final artifact. Retained synthetic cases are intentional test evidence.

Failures should be investigated without deleting SQL rows or ignoring stale
confirmation failures. The failed-operation counter includes the deliberately
rejected stale edit; that rejection does not mark storage unhealthy. Record
actual queue/latency results, not a universal network-capacity claim.

These are protocol/SQL checks, not rendered-client visual or listened sound
acceptance. They do not certify contextual LuckPerms, real Discord delivery,
every failure/interruption point or other Minecraft/server versions.
