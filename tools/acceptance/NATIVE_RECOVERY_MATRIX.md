# Disposable native sale-recovery decision matrix

`sale-recovery-matrix.cjs paper|folia|spigot|purpur` is restricted to the four fixed
loopback 1.21.11 fixtures under `C:/Users/ZenBook/.codex/tmp/edx-native-20260915`.
It verifies the frozen 0.2.14 candidate hash, EULA, port, bind address and absence
of an older helper before changing test data. Never install this helper on a
public server or point the harness at real player data.

Compile `tools/verification/NativeRecoveryMatrixFixture.java` against Spigot API,
package it with `recovery-matrix-plugin.yml` as `plugin.yml`, and place the separate
test JAR at `private/acceptance-20261015-recovery-matrix/helper/NativeRecoveryMatrixFixture.jar`.
Set `EDX_CLIENT_DEPENDENCIES` to the protocol/NBT dependency folder. Java 21 and
Node with `node:sqlite` are required. Minecraft EULA acceptance and authorization
to force-stop these disposable processes must already have been obtained.

Each invocation creates a new unique evidence folder. The initial consistent
SQLite backup and logical state, helper/candidate hashes, exact native inventories,
raw server/client output, crash proof and post-test database are retained. On
normal completion **or test failure**, the harness attempts a clean stop, archives
the resulting SQL files and restores only its isolated economy baseline. Restoring
a stopped disposable test database is not a production sale-recovery algorithm.
Do not blindly rerun after a cleanup failure: inspect the preserved evidence first.

## Nine finite scenarios

| Scenario | Native assertion |
|---|---|
| Intent with no receipt | Two logins leave balance, full inventory and intent unchanged; new sale is refused. |
| Malformed receipt | Same refusal; invalid UUID is not accepted as proof. |
| Unknown receipt | Another UUID does not finalize the owner's pending intent or overwrite its receipt. |
| Wrong owner | Neither the joining account nor the actual recorded owner receives a credit. |
| Staff-held REVIEW | Matching receipt does not bypass staff review or admit another sale. |
| CANCELLED | Matching receipt does not resurrect the cancelled sale. |
| PREPARED | Matching receipt does not promote a sale without its durable debit intent. |
| Disconnect before item removal | Real PluginCommand permission/executor checks and async sale intent, followed by native disconnect before the deferred debit; original items survive, sale cancels, a fresh sale succeeds once. |
| Interrupted recovery | Matching native checkpoint advances intent; a narrowly scoped SQL trigger rejects the recovery credit twice. Verified process termination, trigger removal and same-JAR restart then yield exactly one credit across two further logins. |

The first seven are **explicitly seeded recovery-state tests**, not claims that
each state was produced by an organic crash. The separate test helper initializes
only nine fresh, unique, non-OP identities on their owning threads, gives only
the sell permission, saves full/custom inventories and native receipts, and never
calls EssentialsDX implementation internals. The serialized quote is copied from
an existing real completed four-diamond fixture sale. Interrupted recovery starts
with the matching 35-stack post-debit checkpoint; it never replays item removal.

After completion, run `node tools/verification/recovery-matrix-evidence.cjs <platform> <run>`
for an independent, read-only check of the saved proof, SQLite snapshots and native
player files. It verifies old rows/audits are unchanged, the two eligible credits
exist exactly once, and the successful retry removed only the four plain diamonds
by reconstructing the original full-inventory hash. The `<run>` is the unique
12-character hexadecimal identifier printed by the harness, not a reusable label.

For the disconnect case only, the helper invokes the real Bukkit PluginCommand
directly (including permission/executor checks), then holds that owner's command
frame for at most three seconds while observing the production asynchronous SQL
intent. Brigadier's `performCommand` can defer until the current frame returns and
therefore cannot construct this timing gate. This short intentional test-only
block is **not** installed in the production plugin or presented as a performance
measurement. A missing intent fails the test; no assertion is silently skipped.

The crash helper verifies fresh proof, native inventory/receipt, zero credits,
two production failure logs, exact JAR hash, loopback listener and the precise Java
PID before `Stop-Process -Id ... -Force`. No all-Java kill is used. The fault trigger
is removed only after process exit. Unknown/held states are never "fixed" through
automatic credit, unsafe cancellation or receipt replacement.

Every scenario retains custom name/lore and exact inventory metadata hashes.
Automatic recovery must not fabricate a staff audit. The original staff audit,
foreign owner balance and pre-test SQL baseline are compared explicitly.
Temporary helper/remapped JARs are removed recoverably after stop; synthetic
receipts and player snapshots are retained only in the disposable fixtures/private
evidence, never in a public release.

This finite matrix does not certify physical power loss, independent SQL/native
restores, arbitrary external providers, every timing boundary or every feature.
