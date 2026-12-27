# EssentialsDX 0.4.0 — regional travel verification

**Private/disposable testing checkpoint. Both exact obfuscated artifacts are frozen.**
This is scoped verification, not full network, production, all-version, load,
rendered-client or audio certification.

| Artifact | Bytes | SHA-256 |
|---|---:|---|
| `EssentialsDX-0.4.0.jar` | 15,891,106 | `7772c64cbb8bde23ff5d9429cf6e69e2beb2ede84acd4f1c52059ccaca68b090` |
| `EssentialsDX-0.4.0-Regional-Preview.jar` | 15,886,207 | `87c5a0d52732011db6cb854c304c915068ac33dec4477c0a83ae20de9af4a53c` |

Download/install notes: 0.4.0 checkpoint.
All 400 build inputs match the verified mirror. The private frozen build retains
the mapping and input manifest; the JARs contain neither sources nor mappings.

## Implemented scope

The standalone variant retains all 120 canonical commands. The separate regional
variant hard-depends on MultiRegionDX private API 1.2 and exposes 11 commands:
`rtp`, `spawn`, `tpa`, `tpahere`, `tpaccept`, `tpdeny`, `tpcancel`, `edx`, `day`,
`night`, `afternoon`. Ordinary players receive no default command grants.

The default-OFF regional module provides configurable lime/aqua region/world cards,
destination-worker terrain searches, ownership-checked SDK travel, configurable
countdown and same-backend TPA with authoritative region labels. Shared PostgreSQL
operation/cooldown/restore records use atomic token/session fencing; player writes
and transfer capture share bounded FIFO admission. No SDK classes are shaded.
Install ONE EssentialsDX JAR. Read [the worker guide](MULTIREGION.md).

Homes, profiles, kits, economy, moderation and other standalone stateful services
remain inactive on workers. This does not migrate or merge their data. There is
no cross-backend TPA delivery protocol, general first-entry router, typed provider
port or world-replication implementation. No automatic join/respawn placement can
overwrite a restored transfer arrival in this variant.

## Confirmed corrections

- The packaged regional pool depended on test-runner JDBC pre-initialization.
  Real Folia startup and an isolated plugin-classloader JVM reproduced
  `No suitable driver`. Explicit PostgreSQL driver loading fixes that boundary;
  the isolated obfuscated-JAR probe now opens the actual disposable database.
- The supplied MultiRegionDX beta5 control plane hashed a stored shape's incidental
  object key order. JSONB reordering made a real Folia worker reject valid rectangle
  boundary content. Its serializer now matches the Java worker's existing explicit
  field order. Verification remains enabled; no API, runtime JAR or migration changed.
- A retired origin world could throw while a pending countdown retained a cloned
  weak-reference `Location`. A red regression reproduced it; immutable world UUID
  and coordinate snapshots now cancel safely. Invalid origin admission releases
  its permit.
- Movement immediately cancels an unsent journey; moving out/back between timer
  ticks cannot evade the stationary requirement. Rotation alone remains allowed.
- Wither roses are now rejected by the shared safety validator. The new semantic
  regression failed against the original validator before the correction.
- Regional fractional spawn/TPA heights are rejected and fractional RTP candidates
  skipped before handoff. This matches the supplied runtime's stricter final block
  safety rule. Standalone fractional collision support remains unchanged.

The preview also separates cooldown/storage feedback, retains ambiguous handoff
audit records without replay, validates region/world/worker ownership at use time,
and bounds SDK observers without cancelling provider-owned futures.

## Automated and packaging evidence

The final `full-packaged` rerun passed all 1,428 tests in 146 suites with zero
failures/errors/skips, including real PostgreSQL integration. Both obfuscated JAR
verification tasks passed; 292 internal classes were renamed. Sources/mappings and
private SDK classes are excluded. Obfuscation is renaming, not a decompilation lock.
The earlier pre-JDBC-fix `full-final` pass remains separately preserved.

The coordinated control-plane suite passed 311 tests; two pre-existing
environment-dependent storage tests were skipped. Independent actual PostgreSQL
JSONB casts verified stable rectangle/circle/polygon hashes without accessing any
MultiRegionDX table. Both new shape-order regressions failed before the correction.
The preserved cross-language fixture hash is unchanged.

The separate complete control-plane hotfix ZIP has SHA-256
`d7fc468f8c835a9705518f3c3441954e12210918a24f422116404358d53d73d7`.
All 2,609 manifest files passed verification after extraction. Only
`apps/control-plane/dist/domain/geometry.js` and `BUNDLE-MANIFEST.json` differ from
the original approved beta5 upload. Existing release archives remain preserved.
See the MultiRegionDX project's `docs/BOUNDARY_HOTFIX_2026-11-02.md` and
`release/hotfix/20261102-boundary/` for the private upload and supervised rollout.

The exact standalone JAR passed **96 native assertion groups**, 24 each on
Folia/Paper/Purpur/Spigot 1.21.11 with actual LuckPerms 5.5.87. The scope is the
three time commands, base/other-world permission gates, configured world/preset
reload, disabled/re-enabled module/command behavior and RTP/homes/help menu opening.
This is not an all-command or terrain-completion rerun of every standalone module.
Three additional Folia loading checks passed: missing hard dependency, installed
but unavailable runtime API, and standalone-on-worker refusal before player stores
open. Installed JAR hashes match the frozen artifacts in every accepted receipt.

The exact regional obfuscated JAR
passed **24 native assertion groups** through actual Velocity 3.5.1 build 615,
two Folia 1.21.11 build 14 workers, the stock beta5 runtime JARs and the boundary
hotfix control-plane code, with real isolated PostgreSQL 18.6 and Redis 8.10.2.
The tested route uses new dummy accounts entering a configured EU default server.
It is not a general first-entry/reconnect routing certificate.

The checks include two centred lime/aqua card menus, title countdown packets,
immediate movement cancellation, local spawn, authoritative TPA labels/consent,
RTP arrival at the exact resolved SA candidate, fresh inventory packets containing
one test sword, durable destination contributor restore and increased fencing
token, preserved source handoff audit, post-commit command authority, shared RTP
cooldown refusal, spawn back to EU and two independent restore markers. Both
workers/proxy stopped normally. After shutdown, actual native `player.dat` files
on both workers each contained one sword; those are fenced historical backend
copies, not two concurrently authoritative inventories. No all-item codec or
forced-crash/power-loss claim follows from that check.

The stock runtime emitted nonfatal source-session close refusal while a transfer
owned the session, plus Windows directory-metadata force warnings for its
destination journal. The round trip completed, but power-loss durability on this
platform was not certified. These observed limitations are retained.

Tests use new loopback-only disposable fixtures and the owner's prior test-server/
EULA authorization. All accepted servers exited normally; PostgreSQL/Redis/control
plane shut down cleanly and all 12 fixture ports were checked closed before freezing.
No hosted panel or live server was changed. Final receipts are retained in
`private/acceptance-20261102-regional/final-verification.json`; prior artifacts,
failures, logs and the pre-JDBC-fix build remain preserved separately.

## Preliminary failures retained

Private `acceptance-20261030-regional` and `acceptance-20261102-regional` retain
all preliminary evidence. This includes the wither-rose/world-lifetime red tests,
earlier mock/material/descriptor-count test corrections, the failed real worker
startup, and the before/after JDBC and boundary-hash regressions.

The first standalone native rerun also exposed harness timing assumptions: a
Folia clock query preceded deferred mutation, and permission feedback arrived
after a fixed sleep. The harness now waits for the observable result. One obsolete
Spigot run copied a JAR while a subsequent rebuild was writing it and correctly
failed plugin loading with an incomplete ZIP. That run is excluded from release
evidence. Inputs are now captured once, installed hashes are recorded/verified,
complete ZIP/plugin activation is required, and final natives wait for the build.

The initial network harness compared an authored small-caps label against plain
ASCII and sampled restore state before the asynchronous contributor completed.
It also sent a follow-up command before destination authority was released and
reused an account whose safe saved route was now SA. Those failed runs remain
preserved. The final case uses new accounts, waits for exact destination position,
fresh inventory, the durable restore marker and post-commit command authority;
it never changes private MultiRegionDX session/transfer rows to force success.

## Remaining acceptance

The requested complete Folia/Paper/Purpur/Spigot 1.21.11–26.2 feature/version
matrix, native transfer failure/crash recovery, general reconnect/entry routing,
long-duration multiplayer/load/memory work, rendered GUI/audio review and hosted
restart acceptance remain separate work. The worker variant targets the supplied
Paper/Folia/Purpur runtime; Spigot uses the standalone variant.

Ordinary standalone release workstreams remain in [the release checklist](RELEASE_GATES.md).
Neither bounded queues nor short passing tests prove absence of every security
defect or memory leak, or capacity for a massive network.
