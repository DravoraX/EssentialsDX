# 0.2.9 reliability and new-module guide

This guide describes source behavior, not universal production certification.
See [release gates](RELEASE_GATES.md) for remaining acceptance work.
The implementation remains in 0.2.10; see its [acceptance checkpoint](DEVELOPMENT_VERIFICATION_2026-10-14_GATES.md).
For existing configurations, replace the old `messages.yml` → `economy.sell-use-drag`
drag/deposit instructions with normal-click selection/confirmation instructions.
Preserve other custom messages; owners' existing files are not overwritten.

## Maintenance and IP bans

`modules/maintenance/config.yml` and `modules/ipbans/config.yml` independently
enable their commands/enforcement. The active maintenance switch is persisted,
not the module's `enabled` setting. `/maintenance allow <your-UUID>` must precede
`/maintenance on [reason]` from a player. Allowed UUIDs may also be configured.
Console can turn maintenance off; OP/LuckPerms alone does not bypass the login gate.
Existing players are not automatically kicked. Review saved state before re-enabling.

`/banip <online-player> <1h|7d|permanent> <reason>` requires the command permission,
`essentialsdx.punish.action.ip_ban`, higher role power, the role duration cap, and
permanent authority where applicable. Self-targeting is blocked. Raw IP input is
deliberately unsupported. `/unbanip <reference-UUID> <audit-reason>` preserves the
original record and adds a revocation audit. Shared home/VPN/proxy IPs can affect
innocent users; prefer account bans. Authenticated proxy forwarding must be configured
before using this feature, otherwise the backend may only see the proxy's address.

Policies/audits share `modules/maintenance/data/access.sqlite`, with SQLite WAL/FULL,
an exclusive process lock, a 128-write bounded worker queue, and immutable login caches.
Expiry is checked against the login clock; no repeating ban scan or login-time SQL.
Maintenance allowlist cap: 10,000; active cached IP policies: 100,000. These are local
server policies, **not a distributed/network SQL ban service**. No automatic audit
deletion is provided. Back up the whole private module data folder while stopped.
An HMAC secret is generated per database; never replace or publish it. Reasons are
stored verbatim, so do not paste addresses/secrets into free text. Digesting an address
is privacy reduction, not a claim that the database contains no personal information.

## Sale checkpoints and selection menu

The sell menu now selects native inventory stacks instead of taking deposits.
Left-click your lower inventory to select a preview; click the preview to deselect.
Confirm/cancel retain their existing palette and slots. The legacy `deposit-slots`
configuration now defines **preview slots**. Transfer shortcuts/drags are blocked.
Cancel/close leaves items in native inventory; no return/drop operation is needed.
Selected stacks, permission, module and current price are checked again before removal.
Existing customized menus should update their instructional lore to selection wording.

Built-in SQL sales save their receipt UUID in the **same Minecraft native player
snapshot** as the removed items. On reconnect, a matching owner/receipt can finish
`DEBIT_INTENT` or `ITEMS_SAVED` without debiting again. SQL credit and final status
are atomic. COMPLETE/CANCELLED/REVIEW records are never automatically replayed.
An unresolved earlier sale blocks later sales, so its receipt cannot be overwritten.
There are at most 64 simultaneously admitted sale/reconciliation operations.

Missing/old receipts, uncertain native saves, manual inventory restores, external
providers and physical power loss cannot be inferred safe from item counts. They
still need staff reconciliation and verified backups; use `/edx storage sales`.
Do not independently restore native inventory and economy databases to different
checkpoints. Native `saveData` stays on the owning entity thread and can cost disk
time: this is not an asynchronous native-save or cross-resource atomicity guarantee.

## Location and profile saves

Built-in join/quit and nickname changes use a bounded staged profile queue (128),
with publication and nickname success only after atomic file replacement. Reads
see the last committed profile while saving. Failed actions reject, preserving
that cache; re-admit the action after fixing storage. Periodic session checkpoints
remain, so an abrupt crash can lose elapsed time since the last successful checkpoint.
Shutdown drains admitted changes. Native/physical-failure and large-data acceptance
remain separate from deterministic unit tests.

Legacy primitive location writes now save before publication on worker threads;
imports commit one batch. Tick-thread blocking calls reject before mutation.
Player-facing synchronous API setters are deprecated and unsupported; use the
new asynchronous [home/warp API](API.md). This is an intentional compatibility change.

## Spigot RTP safety

`modules/rtp/config.yml: spigot.require-pre-generated-neighborhood` defaults true.
When Paper's async chunk API is absent, RTP first checks a view-distance+1 generated
neighborhood in bounded slices, without generating it. Only qualifying neighborhoods
are loaded. Pre-generate each configured Overworld/Nether/End search area **and its
view-distance margin** with a separately managed pregeneration tool. Keep world
borders, destination radii and height rules suitable; use `/edx doctor rtp <id>`.

Setting this option false explicitly permits the old synchronous-generation path
and its stall/client-timeout risk. Spigot cannot gain Paper's missing asynchronous
generation API from this setting. Large generated-world I/O and native client chunk
loads still need profiling; this safety check is not a zero-latency guarantee.

## Trusted kit command rewards

See `modules/kits/rewards.yml` (OFF by default). Only an owner may edit the exact
PLAYER/CONSOLE root allowlists and command templates. Player/kit-editor input cannot
create command templates, and no permissions are granted. Recipients additionally
need `essentialsdx.kits.command-rewards.receive`. Only player/UUID/tier/operation
tokens are substituted; no chat or PlaceholderAPI expansion. Max 16 commands per
kit, 1,000 characters each, 64 unresolved per player and 64 active dispatch workers.

Command reservations commit with the kit grant. PENDING can resume; IN_FLIGHT is
persisted before dispatch. Uncertain/in-flight-after-restart outcomes become REVIEW,
never automatically replayed. `/kit review <player-UUID>` includes command references;
audited discard archives the review, not a refund/retry. A true command dispatch
return is **not proof of downstream effect completion**. Arbitrary plugin commands
cannot be made exactly-once or Folia-safe by EssentialsDX: whitelist only independently
verified commands, preferably namespaced. On Folia, avoid vanilla/third-party console
commands that touch entities without scheduling their owner. Permission/configuration
changes are rechecked on their appropriate owner; distributed provider changes are
not atomic with the SQL reservation.
