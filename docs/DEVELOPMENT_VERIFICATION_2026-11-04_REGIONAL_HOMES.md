# EssentialsDX 0.4.1 — shared regional homes

November 4, 2026. The final automated build and scoped exact-artifact native
acceptance passed. The published checkpoint
contains separate obfuscated standalone/regional JARs. This does not mark the
remaining plugin/network release work complete.

| Published file | Bytes | SHA-256 |
|---|---:|---|
| `EssentialsDX-0.4.1.jar` | 15,919,823 | `2343f4c8878e1a8ece43947defe0b68be9d5882e6c7d9d9a3b9814c071f1b298` |
| `EssentialsDX-0.4.1-Regional-Preview.jar` | 15,915,049 | `45ef5066db39a2ce8bfbbdd68e955694b7e2f94c9f57a8f76eb4dd826152b245` |

Internal plugin version: `0.4.1-SNAPSHOT`. Both exact JARs and their mapping are
frozen under `private/build-20261104-regional-homes/`, with a manifest verifying
all **404 build inputs** against the tested mirror. Mapping is not distributed.
The matching control-plane ZIP is the unchanged November 2 hotfix, SHA-256
`d7fc468f8c835a9705518f3c3441954e12210918a24f422116404358d53d73d7`.
No additional MultiRegionDX product code was changed in this checkpoint.

## What changed

The regional JAR can explicitly enable a shared homes service through
`modules/multiregion/config.yml:features.shared-homes`. It implements the approved
API 1.2 typed homes provider, rather than advertising an empty capability or
opening standalone YAML stores on workers. The default remains OFF. The normal
JAR keeps its standalone services.

The new service supports `/home`, `/homes`, `/sethome`, `/delhome`, `/renamehome`
and nested `/home set|delete|remove|rename` forms. Configurable bed/dye pages,
save/delete/rename confirmations, small caps, lime/aqua styling, textures, home
limits and text-only listing reuse the existing homes configuration. A direct
action confirmation needs that action's node, without adding unrelated home
travel authority. Namespaced forms use canonical routing. Existing ordinary
players still receive no automatic command permissions.

Every edit commits the authority fence, home change and immutable edit receipt
in one PostgreSQL transaction. A home revision prevents an older confirmation
from overwriting a rename or a deleted/recreated home. Repeated edit UUIDs return
their original result; conflicting payloads roll back. Concurrent workers share
the allowance check under the same authority lock. Capture and all admitted
player writes use the existing bounded FIFO. Destination restore writes its
marker without replacing global homes from a snapshot.

Home travel resolves current managed-region ownership through the approved API,
rechecks the saved revision before submission and keeps the final safe-block
check enabled. Changing a local home or provider selection cancels its pending
countdown. Selecting another provider refuses new EssentialsDX home edits.
Health/disable reporting is serialized to avoid a late READY report after close.
The new service reuses the four-connection pool/queue and adds no repeating task.

The guide now lists all 205 standalone permissions and all 14 regional nodes
(13 reused, one regional-only). Outdated missing-API and UUID-only maintenance
wording was corrected. Regional setup and command scope are documented separately
from the 120-command standalone catalogue.

## Automated verification

Final phase `full-complete`: **1,442 tests / 148 suites / zero failures, errors or
skips**, including actual loopback PostgreSQL. Both packaging checks passed.
The JARs rename **298 internal classes** and retain resources/notices without
packaging source files, mappings or the compile-only MultiRegionDX API.

The 14 new tests cover shared-store reopen/idempotency/fences, repeated transfer
restore without home replacement, concurrent allowance checks, stale revisions,
rename conflicts, wrong sessions/payloads, newer-schema refusal, dashboard
gestures, action permissions, configuration/permission changes, database failure,
provider selection, text-only use and home changes before SDK submission.
Existing economy, moderation, kit, file-recovery, command and teleport regressions
also passed. This does not make mocked handler checks native feature acceptance.

Preliminary Gradle option/test-fixture failures are retained in the private
evidence. The review path also now handles authority disappearing between
authorization and confirmation creation without throwing an uncaught exception.
The preceding `full-final` phase passed 1,441 tests; it predates the final
text-only-option correction and is not the publication receipt.

## Native acceptance

The final quiet cluster run (`cluster-1793779584331-result.json`) passed **39/39
assertion groups** through two real Folia 1.21.11 workers, Velocity 3.5.1 build 615,
actual PostgreSQL, isolated Redis and matching MultiRegionDX beta5 runtime with
the unchanged November 2 boundary hotfix. Required capabilities included both
`player-data` and real `homes`. The fixture's read-only plugin called the selected
typed provider's `list` and `resolve` on both workers against the obfuscated JAR.
The probe and injected database fault rule do not ship in the product.

The run passed the five-bed/dye dashboard, namespaced save, confirmation before
mutation, rapid duplicate clicks, durable rename, permission revocation before
confirmation, cancelled deletion and confirmed single-use removal. A sequence
proved the injected receipt trigger actually ran: the failed receipt rolled back
the preceding home change and sent no success. Removing the rule allowed a fresh
reviewed save to commit normally.

Travel checks passed local spawn/title countdown, movement cancellation,
same-backend TPA region labels/consent, EU→SA RTP, SA→EU bed-click home travel,
EU→SA→EU spawn, exact chosen coordinates, cross-worker cooldowns and authority
release. Four durable restore markers were recorded. Home revisions survived
restore unchanged; no standalone player stores opened. Known thread/linkage error
signatures were absent from the three runtime logs.

After all Java workers stopped, a new PostgreSQL connection verified exactly the
four successful home-edit receipts, one remaining SA home, absence of the deleted
EU home and four restore markers. Independent native `player.dat` checks found
exactly one test sword in each stopped backend copy. Those are fenced historical
copies, not concurrently authoritative inventories. These clean-stop checks do
not certify arbitrary-instruction power loss or every native transfer-crash case.

The same standalone artifact passed **24 groups on each of Folia/Paper/Purpur/
Spigot 1.21.11** (96 total), with real LuckPerms 5.5.87: time commands, grants and
denials, world gates, reviewed reloads and scoped menu regressions. Three separate
Folia negative loading runs passed: missing hard dependency, missing approved
service, and standalone JAR on a worker. These are scoped checks, not every native
command/GUI flow. All servers, control plane, Redis and PostgreSQL stopped cleanly;
the final verifier confirmed all 12 fixture ports closed.

The first native cluster attempt (`cluster-1793778578785-result.json`) is retained
as failed. Its first 17 groups, including forced receipt rollback, retry, rename,
typed provider access and permission revocation, passed. The subsequent TPA
region lookup reported unavailable while the stock MultiRegionDX runtime logged
Redis consumer connection retries; the harness timed out waiting for positive
TPA feedback. Later loopback probes returned Redis PONG in 56 ms and control-plane
readiness 200 in 113 ms. The unchanged-artifact quiet rerun passed as recorded
above. The evidence does not
prove a single root cause or certify operation under competing startup load;
no safety timeout was relaxed and the failed receipt is not removed.

## Remaining scope

This closes the optional shared homes adapter within the scopes above.
There is no automatic standalone-home migration. Regional settings
require restart. Whole-number feet heights and exact SDK safety remain deliberate;
standalone nearby recovery and per-module countdown overrides are not applied to
regional homes. Use the regional common countdown.

Warps, kits, economy, profiles/nicknames, moderation, signs and other standalone
stateful services remain inactive on workers. Cross-backend TPA, general entry
routing, retention planning, native transfer-crash qualification, complete
platform/version/feature coverage, sustained capacity/memory testing, actual-host
restart and rendered/audio acceptance remain open. Previous scoped standalone
reliability evidence remains valid for its recorded artifacts; it is not reset
or relabelled as a new full-feature pass. See the [release checklist](RELEASE_GATES.md).

Private evidence: `private/acceptance-20261104-regional-homes/`.
The machine-checked final receipt
identifies the exact test XML, native results, installed hashes, persisted-state
checks and cleanup. Read [regional setup](MULTIREGION.md) before enabling homes.
