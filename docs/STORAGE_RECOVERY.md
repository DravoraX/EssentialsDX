# Storage, backups and recovery

On Standalone, the backend in `storage.yml` controls **built-in economy balances, transactions and sale records only**.
Locations, homes, warps and profiles still use local YAML. Moderation/cases and
independent speed preferences use separate local SQLite databases.
External Vault providers own their data; their transaction/rollback guarantees cannot be supplied by EssentialsDX.
All storage changes require a full server restart; `/edx reload` only previews them and records a restart notice.

## Regional kit storage

Regional purchases and upgrades commit kit state and any shared PostgreSQL
payment together. Collection reserves the exact stacks and quantities that
will be delivered. Only a verified receipt in the origin worker’s native
player file completes the delivery. An unresolved reservation blocks managed
travel even when new kit claims are disabled. For XP upgrades in 0.4.25,
PostgreSQL reserves the exact tier and number of levels before debiting the
player. Only the matching native receipt can finalize the tier. Reconnecting
to the origin worker can settle a verified debit without charging again.

- `/edx kit-storage pending <player-uuid>` shows the receipt UUID, operation type and origin worker.
- `/edx kit-storage audit <receipt-uuid>` shows the saved reason and the quarantined stack count or reviewed XP cost.
- `/edx kit-storage abandon <player-uuid> <reason>` previews the pending operation on its origin worker console. After reviewing the native save and confirming the player is offline, enter the printed `... confirm <review-token>` command within 60 seconds.

Abandonment releases the travel hold and quarantines any reserved stacks.
Items already present in the player inventory stay there. For an ambiguous XP
debit, abandonment records the reviewed cost and leaves the player’s native XP
and existing kit tier as they are. Keep PostgreSQL and the worker's native
player-data backups together. Staff inspection uses `essentialsdx.regional.status` and
`essentialsdx.kits.review`. The console also needs
`essentialsdx.kits.review.abandon` to quarantine a reviewed delivery.

## Regional shared sales (0.4.23)

Regional uses the shared PostgreSQL database configured
in `modules/multiregion/config.yml`.
`features.shared-sales` defaults to `false`. Stop sale traffic, preserve a matched
backup of shared SQL and every worker's native player data, then upgrade **all
Regional workers** before opting in and restarting. Do not downgrade a shared
database to an older sale writer that does not understand worker-bound records.

The shared SQL record binds the sale UUID, player, amount and item payload to its
origin worker, session and fencing token. A durable `DEBIT_INTENT` precedes native
item removal. Credit waits for the exact sale receipt to be verified in the
origin worker's saved player file, not merely in memory or after a successful
return from `Player.saveData()`. The native save stays on the player's owner;
verification and SQL work run off-thread. A valid current authority and the
original receipt are required before the credit/transaction/final state commit
together. Missing, mismatched, unreadable or timed-out proof stays unresolved.

| Regional state | Meaning and response |
|---|---|
| `DEBIT_INTENT` | Inventory removal/save may or may not have happened. Reconnect on the **origin worker** with a matching saved receipt can reconcile once without removing items again. Without proof, retain the record and review. |
| `COMPLETE` | The SQL payout is committed. Repeated processing must not credit it again. |
| `REVIEW` | Credit was rejected or the record needs operator review. Do not blindly retry or refund. |
| `CANCELLED` | The live flow proved no debit began, **or** an operator explicitly abandoned an unresolved sale. This state alone does **not** prove items were retained or returned; inspect the cancellation audit and native data. |

Unresolved Regional rows block new sale admission and managed travel/contributor
capture. Do not delete a row, clear a receipt or change its state to bypass this
guard. A different worker cannot complete a sale from its SQL record alone.
Turning new sales off leaves inspection and eligible same-origin reconnect
reconciliation available. If the origin worker or matching native backup is
unavailable, preserve the evidence and reconcile manually; there is no remote
credit override, automatic refund or item-return mailbox.

### Regional storage commands

Reads require `essentialsdx.regional.status` and `essentialsdx.admin.storage`.
Player replies also require the same live worker session and permissions when
the result is delivered. One action per operator and at most 16 per worker are
admitted; excess requests fail immediately without creating more storage work.

- `/edx storage pending [page]`: 20 Regional records per page and the total unresolved count; page numbers are bounded to 1–10001.
- `/edx storage transaction <UUID>`: the Regional sale's player, amount, state, origin worker/session, fencing token and creation time. This is not Standalone's generic money-result reader.
- `/edx storage audit <UUID>`: the latest 20 confirmed Regional cancellation events, including actor, reason, UTC date and audit ID. It is not a complete inventory-action log.
- `/edx storage cancel <UUID> <reason>`: **local console only**, additionally requiring `essentialsdx.admin.storage.cancel`; players and RCON cannot execute it. Supply an 8–240-character reason without control characters.

Cancellation is deliberate abandonment, not recovery credit. Independently
reconcile the native inventory, saved receipt and SQL payout first, and keep the
player offline during review. The origin worker requires no active local player
session, sale or write authority. The preview stores the exact sale state and
reason, then prints `/edx storage cancel <UUID> confirm <review-token>`.
The token is one-use, expires after 60 seconds and cannot authorize another sale.
The final action uses the player's write queue and short-lived authorization;
a changed record, newer outcome, active session or stale guard refuses it.

Only origin-bound `DEBIT_INTENT` or `REVIEW` rows without a successful payout can
be cancelled this way. State and actor/name/reason/date audit commit together in
`edx_region_sale_cancel_audit`; original item data is retained. **No money or
items are granted, removed or returned.** After an uncertain database response,
inspect `transaction` and `audit` before taking another action. Regional does not
expose the Standalone `recover` or SQLite `backup` subcommands. Back up PostgreSQL
and the matching native player data using your host's tested backup procedure.

## 0.4.22 saved inventory verification

Standalone built-in SQL sales verify the exact operation receipt in the primary
world's current player file before recording `ITEMS_SAVED` and crediting the
balance. Reconnect uses the same disk check before completing the sale once.
The verifier reads asynchronously. The native save remains on the player's
owning thread. Minecraft stores these files under `playerdata` in 1.21.11 and
`players/data` in the 26.x world layout.

A skipped save, unreadable data or missing receipt leaves the sale pending.
Use `/edx storage pending` to find the reference. Review the saved inventory and
transaction record before deciding how to resolve it. Operators reviewing
pre-upgrade `ITEMS_SAVED` records should verify the original inventory evidence
before manually crediting them. The checkpoint still spans Minecraft storage
and SQL, so independently restored backups require reconciliation.

## 0.2.9 staged changes and native sale receipts

Join/quit and nickname changes stage before committing/publishing; admitted legacy
location and migration writes also save before publication. The new selection-only
sell menu never takes physical item deposits. Built-in native inventory checkpoints
carry a receipt used to complete a matching pending SQL sale once on reconnect.
Unproved/old receipts and independently restored native/SQL backups still require
manual review. Elapsed session time since the last checkpoint remains bounded loss.
Maintenance/IP policies have a separate private local SQLite database; the
economy backup command does **not** cover that database. Back up the full plugin
data directory while stopped. Read the [0.2.9 limits and upgrade guide](RELIABILITY_0_2_9.md).

The 0.2.2 source adds [audited history archiving](HISTORY_ARCHIVING.md): a separate
append-only moderation SQLite table controls ordinary history visibility without
deleting punishment records or changing enforcement/escalation. Archive rows are
committed before confirmation. Back up the full data folder before upgrading.

## 0.2.11 cross-server sale admission

Built-in live sales now reserve the player and record `PREPARED` in one SQL
transaction. A per-player `edx_sale_admission` row provides the PostgreSQL row
lock; SQLite uses its immediate writer transaction. Two independent server pools
cannot both pass a separate pending-sale check and overwrite the only native
receipt. Reserving a sale does not create/reset a balance or grant money. One
small database row remains per admitted player, not an unbounded task queue.
Existing unresolved legacy records remain intact and block new admission until
reviewed. Normal completion/cancellation permits another sale. Do not delete
pending records or lock rows to force a retry after an uncertain outcome.

The lower-level implementation `prepareSale` method remains for legacy import/test
fixtures; live sales use `prepareSaleIfIdle`. Internal implementation classes are
not the supported third-party API. This guard does not synchronize Minecraft
inventories between independent servers or make manual restores/power loss atomic.
Upgrade **every node sharing this economy database** before relying on this guard.
Older nodes and unsupported direct SQL writers do not acquire the admission lock;
a mixed-version rolling deployment cannot provide this new guarantee. Stop sale
traffic during the coordinated upgrade and preserve existing recovery records.
Read the [0.2.11 verification and limits](DEVELOPMENT_VERIFICATION_2026-10-15_RELIABILITY.md).

## 0.2.7 speed preferences

`modules/utility/data/speeds.sqlite` stores independent walk/fly overrides, with
WAL/FULL, exclusive ownership and one admitted asynchronous writer. Success follows
commit; cached restoration runs on the player's owner. Back up the complete module
data folder while stopped, retaining any SQLite sidecars. An unsupported schema,
corrupt preference or missing main database with recovery sidecars stops safe
initialization instead of creating empty preferences. An uncertain commit pauses
changes until restart/review. See [speed configuration and permissions](PLAYER_SPEEDS.md).
The economy-only `/edx storage backup` does not back up this separate database.

## 0.2.5 profile checkpoints

Active players' elapsed playtime is included in a snapshot every
`profiles.checkpoint-seconds` (default 60; allowed 10–300). This setting lives in
`storage.yml` and requires a restart. One lightweight timer queues an asynchronous
write; overlapping ticks do not build an unbounded write queue. A failed or
rejected writer is retried on the next tick, including after the last player
disconnects. A successful checkpoint does not reset live session time, so quit
and shutdown do not double-count it. The timer is cancelled on plugin shutdown.

The last successful checkpoint is recoverable after an abrupt JVM exit; progress
since then can still be lost. Failed disk writes can extend that window. This
checkpoint feature alone did not make nickname changes commit before their replies;
the 0.2.9 staged mutation flow described above adds that ordering. Neither makes
the whole profile file safe for simultaneous writes by multiple servers.
Keep one server per local data folder and preserve the `.bak` file.

## 0.2.4 YAML safeguards

The shared YAML writer validates replacement YAML before changing the current
file or its backup. Atomic replacement is mandatory: an unsupported filesystem
causes a failed save instead of silently falling back to a potentially torn move.
Failed replacement leaves the prior primary snapshot available; a backup-write
failure prevents replacement of the primary. Temporary files are cleaned up after
ordinary failures. An abrupt process exit can leave a temporary file; it is never
automatically treated as authoritative data.

If the primary file is missing but its `.bak` exists, profile/location/legacy
economy loading and empty-database economy migration refuse to initialize empty
data. Stop the server, copy the entire data folder somewhere safe, review the
backup's contents and restore the intended snapshot to the primary path. Restart
and verify the recovered records. Do not simply delete the backup to bypass the
error. Existing populated SQL economies remain authoritative and do not reimport
old YAML balances.

These 0.2.4 filesystem safeguards alone did not make write-behind mutations durable
before acknowledgement; the staged 0.2.9 publication flow adds that ordering.
Native inventory and SQL commits still remain separate.
Filesystem atomic-rename support is required; physical power-loss and network
filesystem guarantees are still outside the verified scope.

## Home confirmations in 0.2.0 development builds

`/sethome`, `/home set`, `/delhome`, `/home delete/remove`, and confirmed home-menu
create/delete/rename actions now stage a proposed snapshot, write it on a worker,
then publish the new homes and send success on the player's entity scheduler.
The existing schema and storage path are unchanged; no home migration is needed.
An accepted write continues if the player disconnects; a retired player receives
no callback. A success message means the file write finished, not merely that a
save was queued. Before that point, reads retain the previous home.

Only one staged location change is admitted at a time. Other location mutations
receive a retryable busy message instead of building an unbounded queue. This is
a conservative reliability tradeoff, not a demonstrated large-network capacity
claim: each save still serializes the local location snapshot. Permissions, home
limits and world policy are checked on the entity thread at admission; later
permission revocation does not undo an already admitted write.

Writes retain a verified previous `.bak`, force the temporary file and replace the
destination atomically where the filesystem supports it. Abrupt JVM-exit tests
do not certify physical disk/power-loss guarantees or network filesystems. Keep
production data on local storage and take tested backups. Do not manually edit
the location file while the plugin is running.

Historical 0.2.0–0.2.8 legacy API/migration/profile paths used write-behind and
were not covered by the home-command acknowledgement contract. **0.2.9 changes
that boundary**: legacy primitive locations/imports commit before publication;
tick-thread blocking calls and synchronous Player setters reject. Use the new
asynchronous API. Built-in profile actions stage before commit/publication; periodic
session-time loss remains bounded by the last successful checkpoint. See the
[current upgrade guide](RELIABILITY_0_2_9.md). Grouped setup/configuration saves
still use their separate journal.
On an error, no success is sent: reopen `/homes`, review the console and retry only
after fixing the storage problem. There is no automatic `.bak` rollback that could
silently replace more recent data.

The unchanged 0.2.13 JAR passed [native file-replacement failure and process-stop
checks](DEVELOPMENT_VERIFICATION_2026-10-15_FILE_DURABILITY.md) on all four named
1.21.11 platforms: failed home create/rapid reviewed rename/nickname changes were
not published, a fresh retry committed once, and acknowledged home/nickname data
survived abrupt process termination and two recovery logins. This is scoped
acceptance, not physical power-loss or every-operation coverage. Session elapsed
time after the latest durable checkpoint can still be lost.

### Warp and spawn confirmations in 0.2.1 development builds

`/setwarp`, `/delwarp`, `/setspawn` and `/setfirstspawn` now use the same bounded
save-before-confirmation pipeline. They capture the location on the caller's
owning thread, stage/serialize/write on a worker, and publish only after the write
finishes. Replies return to the player's entity scheduler (or the global scheduler
for console warp deletion). A deletion compares the reviewed location, so a stale
request cannot delete a replacement warp. The two spawn locations remain independent.

The atomic-write, backup, admission-time permission, disconnect and physical
power-loss limitations above also apply. There is no schema migration. Setup,
home, warp and spawn writes share admission rather than overwriting each other's
pending snapshots. Since 0.2.9, primitive legacy location/migration APIs commit
before publication and reject calls that would block a server tick thread;
synchronous Player setters are unsupported. Prefer the documented async API.

Use distinct relative paths with forward slashes. Validation rejects paths that
collide with configuration, another repository, its backup or SQLite sidecars
(including case-only aliases), and refuses `recovery/`, `backups/`, symlinked,
escaping or non-regular targets. It also checks existing hard-link aliases.
An explicit SQLite economy may reuse its own legacy economy ledger as described
below. These checks run during configuration review, not on player event threads;
they do not prevent an external administrator from changing the filesystem later.

## Choose a backend

| Backend | Appropriate use | Important boundary |
|---|---|---|
| YAML | Compatibility for existing installations | Automatically imports once into `<storage.economy-file>.sqlite`; the YAML is retained but no longer written |
| SQLITE | One server needing durable transactions | Keep the database on a local disk, never a shared/OneDrive/network folder in production |
| POSTGRESQL | Several servers sharing balances | Same database, starting balance, maximum and precision on every server; other data is not network-shared |

For SQLite, set `economy.backend: SQLITE` and keep `economy.sqlite-file: data/economy.sqlite`.
For PostgreSQL, set `economy.backend: POSTGRESQL`, then fill the host, port, database and username.
Provide the password through the named environment variable before launching Java. Use `ssl-mode: verify-full`;
the `disable` option is only for an isolated loopback test database. The account needs schema/table creation
permission at first startup. The pool is capped at 16 connections per server (SQLite always uses one).

The built-in SQL backend is initialized at startup even if AUTO subsequently selects an external Vault provider.
Do not configure an unused/unreachable SQL backend when an external provider owns the economy.

## Migrate existing YAML balances

**Upgrade behavior:** an existing `economy.backend: YAML` now automatically creates a verified backup
and imports its accounts into `data/economy.yml.sqlite` (or the configured legacy path plus `.sqlite`).
That ledger becomes authoritative. Keep the existing backend setting on upgrade. If later switching
to `SQLITE`, point `economy.sqlite-file` at the SAME ledger; otherwise it selects a different database.
Fresh installations default to `SQLITE` at `data/economy.sqlite`. Never downgrade to an old YAML-only
JAR after money has changed: the retained YAML balances are intentionally stale.

For an explicit migration to a different SQLite/PostgreSQL target:

1. Stop the server and back up its entire EssentialsDX directory.
2. Configure an empty SQLite/PostgreSQL target. Do not point at another network's database.
3. Review the source `storage.economy-file`; set `economy.import-yaml-into-empty-database: true`.
4. Start once. The importer verifies a byte-for-byte source backup and imports all accounts in one SQL transaction.
   Invalid account data rejects the import. Existing SQL accounts are never overwritten. The original YAML remains.
5. Inspect balances, then set the import switch back to false for the next restart.

**Do not switch back to old YAML balances after players have transacted in SQL.** That would restore stale balances.
There is no automated SQL-to-YAML migration or schema-upgrade framework for a future schema yet.

## Durable moderation and cases

The path `storage.moderation-file` remains the legacy YAML import source; the live database is that
path plus `.sqlite` (default `data/moderation.yml.sqlite`). Startup preserves the original YAML,
creates a byte-verified uniquely named backup and imports records in one transaction. Bad YAML or
an unsupported schema aborts initialization rather than inventing empty history.

Punishment issue/revocation changes and immutable audit payloads commit together before the cached
enforcement view changes or a success message is sent. Identical record IDs are idempotent; reuse
with different facts is rejected. The queue is capped at 128, and stale queued authorizations expire.
Event-time movement/chat/login checks use a player-indexed cache, not SQL. A failed or uncertain
commit pauses writes until restart/review; do not blindly repeat commands under new record IDs.

Cases have a separate append-only event table in the same local database. Evidence corrections,
assignments, appeal references, closing and reopening keep earlier revisions. `/cases audit` shows
the latest 20 events; all older events remain stored. Reports do not issue punishments. Reference a
case UUID in punishment evidence; closing a case does not automatically revoke a punishment.
EssentialsDX redacts `/report` and `/cases` arguments in its own command-spy/staff logs.
Minecraft, proxies and other plugins may still log the original command independently.
Use private reference IDs rather than passwords/secrets, and restrict access to server logs.

Back up moderation with the server stopped, including any remaining `-wal`/`-shm` files. Restore into
a separate disposable server and inspect histories/cases before deployment. Do not copy only the live
main SQLite file or share it across server processes. Moderation/cases are **not network-synchronized**.
SQLite uses WAL plus `synchronous=FULL`; durability still depends on the filesystem/storage honoring
flushes. See [SQLite synchronous documentation](https://www.sqlite.org/pragma.html#pragma_synchronous).

Player-owned permission checks/address capture/enforcement run on entity schedulers, staff checks
on the staff scheduler; LuckPerms offline protection uses its cached API. These snapshots cannot make
an external permission change and a database commit globally atomic. A kick is an audited one-time
action, not a persistent reconnect ban. See [Paper/Folia scheduler guidance](https://docs.papermc.io/paper/dev/folia-support/).

## Interrupted configuration and setup saves

Plugin-managed configuration saves use the local recovery journal
`recovery/file-transactions.sqlite`. The setup wizard writes its reviewed settings,
regular spawn and first-join spawn under the same recovery decision. Settings are
published to the running plugin only after the file group commits. A changed
`storage.file` path must be applied and the server restarted before changing spawn
positions through the wizard.

The journal records checksummed before/after copies before replacing any file.
At startup, **before configuration, defaults or locations load**:

- `PREPARED`: an interrupted, uncommitted save restores the previous file group.
- `COMMITTED`: a committed save finishes the new group if cleanup was interrupted.
- A file matching neither reviewed copy stops startup recovery, preserving the
  owner's edit and the journal for investigation. It is not silently overwritten.

An uncertain save pauses further configuration writes; a setup transaction also
protects its location file from later saves/shutdown overwriting the recovery data.
`/edx doctor` reports this pause. **Do not repeat the operation or delete the journal.**
Stop the server, back up the whole plugin folder (including `recovery/` and any
SQLite `-wal`/`-shm` siblings), then restart. If recovery reports a conflicting file,
keep that backup and resolve the reported path with support before attempting to
restore any version. There is deliberately no automatic "ignore conflict" option.

Recovery snapshots can contain **private configuration values**. Restrict access
to the plugin directory and backups; never publish the database or upload it in a
public support report. Completed snapshots are deleted from the journal, but this
does not promise secure erasure from the filesystem or earlier backups.

Use one server process per plugin data directory and a local filesystem supporting
atomic file replacement. Groups are bounded to 128 files, 64 MiB per file and
256 MiB total before/after data. Symlinked targets and paths into `recovery/` or
`backups/` are refused. An unsupported filesystem fails the save for review instead
of falling back to a potentially torn overwrite.

This is **process-crash recovery**, not simultaneous multi-file visibility to
external readers, a power-loss guarantee or a transaction over manual editor
changes. Built-in home/warp/spawn commands use their single-file durable pipeline;
legacy location writes also commit before publication. Profiles use staged,
coalesced YAML commits, separate from the grouped configuration journal.
Payments, sales and moderation have their own SQL records described here.

## Payments and sale checkpoints

### 0.2.3 development: atomic SQL sale completion

The 0.2.3 source finalizes a built-in SQL sale in one transaction: the account
credit, its replay-protected transaction record and `COMPLETE` status commit
together. A rejected credit and `REVIEW` status also commit together. Both normal
sales and confirmed `/edx storage recover` use this path. It loads the original
account/amount from the sale record, not a live player object on the worker.
Older `ITEMS_SAVED` rows that already have a matching credit can finish without
paying again; conflicting transaction details fail closed. Ineligible states are
never credited merely because an administrator supplies their UUID.

Atomic SQL completion first appeared after the packaged 0.2.2 checkpoint. It does
**not** merge Minecraft inventory saves with SQL or make external providers atomic.
Since 0.2.9, a matching player-owned native receipt can reconcile its pending
`DEBIT_INTENT`; unproved/ambiguous records still need review. The unchanged 0.2.14
JAR passed [the finite native receipt/recovery matrix](DEVELOPMENT_VERIFICATION_2026-10-15_RECOVERY_MATRIX.md)
on all four 1.21.11 platforms, including actual pre-removal disconnect and restart
after a failed recovery credit. Physical power loss, every machine-instruction
boundary and independently mismatched restores are operational limits, not claims
made by that test.

SQL account changes and their transaction record commit together. Repeating an identical UUID/payload returns the
recorded result without applying money again. Reusing a UUID for different details is rejected. A connection failure
can leave a commit outcome unknown; inspect the reference before retrying. `/pay` does not provide an end-user retry token.

Minecraft's inventory save and a JDBC commit cannot form a single atomic transaction. The following state/command table describes **Standalone** sales; Regional's origin-bound workflow and different cancellation meaning are documented above:

| State | Meaning | Safe response |
|---|---|---|
| PREPARED | Captured item data and quote recorded; durable debit intent has not started | Since 0.2.12, review `/edx storage cancel UUID`, then append `confirm` within 60 seconds to cancel/audit only this unstarted reservation; never credit blindly |
| DEBIT_INTENT | About to remove items, or checkpoint outcome is uncertain after interruption | A matching owner/native receipt may reconcile once on reconnect; otherwise compare player data, audit and transaction before manual action |
| ITEMS_SAVED | Native player inventory checkpoint returned successfully; credit may be missing/already committed | Review `/edx storage recover UUID`, then repeat with `confirm` within 60 seconds |
| COMPLETE | Credit succeeded and sale is complete | No replay/refund needed |
| CANCELLED | Cancelled before item removal | Items were not sold |
| REVIEW | Credit rejected after checkpoint; exact item data retained | Manual item/transaction review; no automatic overflow drop or refund |

The explicit staff recovery command credits only `ITEMS_SAVED`, using the original
UUID and exact amount. Separately, reconnect receipt reconciliation can prove and
advance its matching `DEBIT_INTENT`; it never repeats inventory removal.
This depends on the server's native `Player.saveData()` behavior; successful return is not a guarantee against every
hardware/filesystem failure. The checkpoint must run on the player's entity thread and can cause disk latency.
Uncertain refunds are not automatically replayed. An administrator must reconcile REVIEW/DEBIT_INTENT cases using
the `edx_sales.items` data and player inventory/transaction history. There is not yet a graphical item-return mailbox.

Permissions/module availability, item identity and current quote are rechecked before removal. Rapid repeated clicks
share a bounded per-process gate and the durable cross-server admission guard.
Metadata-bearing custom items are excluded by default. Quotes round down to the
configured precision; a zero-value quote consumes nothing. The sell menu selects
previews while items remain in the player's native inventory. A player closing
the chest or clicking its confirmation button submits the same sale. Unsold
items stay in the native inventory, including when a player disconnects before
submission.

## Administration

The **Standalone** commands below require both `essentialsdx.command.essentialsdx` and `essentialsdx.admin.storage`. Regional uses the separate bounded command workflow above; do not apply these recovery-credit instructions to a Regional sale.
New cancellation audit outcomes require a 0.2.12-aware audit reader. Preserve a
matched full backup before upgrading; do not downgrade an updated live database
and assume older builds understand these records.

- `/edx storage pending [page]`: 20 records per page, with the full pending count; older builds silently listed only the first 100.
- `/edx storage transaction UUID`: inspect a durable money result.
- `/edx storage recover UUID`: preview eligible credit recovery; append `confirm` to apply.
- `/edx storage cancel UUID`: preview an unstarted PREPARED reservation; append `confirm` within 60 seconds. Requires **also** `essentialsdx.admin.storage.cancel` (default op). Atomically marks CANCELLED and records staff UUID/name/date with `CANCELLED_UNSTARTED`. It neither grants nor removes money/items, never deletes the original payload, and refuses every later state. If a concurrent live sale advances to DEBIT_INTENT, cancellation loses safely. A failed audit rolls the cancellation back. A cancellation review cannot authorize a recovery credit or vice versa.
- `/edx storage audit UUID`: inspect the latest 20 staff-confirmed recovery outcomes for this sale.
- `/edx storage backup`: create a verified SQLite snapshot under `backups/sqlite/`.

Since 0.2.13, these administration commands admit **one running storage action per
operator and at most 16 across this server**. Excess requests return a busy message
immediately; they do not start or queue another action. Wait for the running action
to finish before retrying. `/edx debug` reports `Storage admin actions: N/16`.
The budget applies to inspection, backup and recovery alike, not ordinary player
payments/sales. It is local to each server, not a network-wide quota or a command
to cancel a running database operation. No new permission/configuration is needed.
Worker completion, failure or scheduling rejection releases its admission safely.
Recovery confirmations still recheck permissions on the operator's owner thread;
revocation during a database read refuses mutation and consumes the old review.
After restoring permission, preview the exact action again before confirming.

Since 0.2.6, staff-confirmed `ITEMS_SAVED` recovery writes the actor and outcome to
`edx_sale_recovery_audit` in the same SQL transaction as the credit and final sale
state. A duplicate confirmation records `ALREADY_COMPLETE` but never pays twice;
a rejected credit records `CREDIT_REJECTED` and leaves manual item review. The
table is added to existing 0.2.x SQL databases on open. The audit covers confirmed
staff recovery, not every failed preview or native inventory action. Recovery
confirmations are also logged with the sale UUID and operator. Restrict database access and backup access:
sale records contain player identities and serialized item data. They are not permission grants or executable commands.

## Test backups before relying on them

YAML writers force a temporary file, retain a verified previous `.bak`, then replace the current file. They refuse to
overwrite syntactically corrupt originals. Configuration saves retain ten verified ZIPs under `backups/configuration/`.
SQLite backup uses VACUUM INTO and integrity_check, not a live copy of only the main WAL database file.

Restore a backup into a **separate stopped test server/database**, inspect known balances and transaction IDs,
then decide on production recovery. PostgreSQL backups use your database administrator's `pg_dump`/`pg_restore` tooling;
the plugin does not pretend a local file copy can back up a remote database. The isolated test fixture successfully
restored 201 transaction rows and exact balances `12.12345678` and `100` from a PostgreSQL custom-format backup.
Storage/device-level power-loss behavior and real network failure injection still require deployment-specific tests.

Vault/VaultUnlocked's classic API is synchronous. EssentialsDX dispatches its own SQL command work off-thread, but
cannot make another plugin's synchronous Vault call nonblocking. Test each shop/job plugin before choosing network SQL.
