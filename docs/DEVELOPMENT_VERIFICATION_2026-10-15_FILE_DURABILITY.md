# Native file-durability acceptance — October 15, 2026

Additional evidence for the **unchanged 0.2.13 JAR**, not a new plugin build or a
universal production certification. This test targets ordinary home/profile writes,
not the grouped configuration/setup transaction journal.

## Exact scope

`EssentialsDX-0.2.13.jar`, metadata `0.2.13-SNAPSHOT`, 15,775,381 bytes.
SHA-256: `9d44fd527bf49da321db62dfec5f91b5a656037832519dfe46badc44efc160c7`.
The earlier [744-test build/API/obfuscation record](DEVELOPMENT_VERIFICATION_2026-10-15_STORAGE_ADMISSION.md)
is retained unchanged; those tests were **not rerun or added to** in this native-only
checkpoint. No production Java/resource/schema/permission/API/version change.

Private manifests, backups, raw protocol/server logs and process proofs:
`private/acceptance-20261015-file-durability`. The
[repeatable procedure](../tools/acceptance/NATIVE_FILE_DURABILITY.md) and three
test scripts remain outside the plugin JAR. No companion test addon is installed.

Native fixtures: Minecraft 1.21.11 on Paper build 132, Folia build 14, Spigot
4598-Spigot-56165ca-d74c5d8 and Purpur build 2568, Windows 11, Java 21.0.12.1.
Paper has Vault 1.7.3-b131 and Folia VaultUnlocked 2.20.1, but balances are built-in;
no external economy provider or live network is involved. All listeners bind only
to loopback, with existing disposable OP DXAudit; no new OP/permission grant.

## Actual native filesystem failure, then confirmed-save process termination

Each platform starts with backups of the full plugin folder/native player data,
an original null nickname and no reserved test home names. The ordinary commands
save a baseline home and `EDXBefore` nickname before injecting a failure.

A hidden, separate PowerShell child opens exactly `data/locations.yml` and
`data/profiles.yml` for reading with Windows replacement/deletion denied. Contents
are not edited and readers still work. Explicit input/EOF or a 20-second failsafe
releases the locks. Failure checks must finish while locks are held, within
15 seconds, so a timeout cannot manufacture a pass.

While replacement is denied, the harness requires:

- `/sethome edx_dur_denied` reports an unconfirmed save; the location file hash
  stays unchanged and `/home edx_dur_denied` reports that it does not exist.
- A reviewed `edx_dur_base` → `edx_dur_saved` rename receives five rapid confirmation
  clicks, reports failure and retains the original saved home, without a success.
- `/nick EDXRejected` reports failure, leaves `EDXBefore` saved/applied, and
  `/realname` resolves the old name but not the rejected name.

After releasing both locks, a **fresh** reviewed rename with five clicks commits
once; a new nickname command commits `EDXCommitted`. Proof is written only after
both success replies and persisted values are checked. A separate watcher verifies
fresh proof, artifact/location hashes and the exact loopback Java listener PID,
then force-stops only that disposable Java process, without plugin shutdown.

Offline checks require the saved home, committed nickname, original first-join
timestamp and non-regressing checkpointed playtime. The **same JAR** restarts.
Two living protocol logins check the live home GUI/cache and applied nickname,
one native home teleport, and no reappearance of a rejected change. Cleanup uses
ordinary confirmed deletion/nickname reset, then clean shutdown and stopped-file
verification. It does not replace whole databases or silently reset unrelated data.

## Four-platform results — passed

All four complete `final-a` workflows passed: preparation, failure/retry/force-stop,
offline checkpoint, two-login recovery/cleanup and final stopped-file checks.
The force-stop proof timestamps below are Unix milliseconds; the delay is from
fresh persisted-success proof to process termination, not from the first write.

| Platform | Fresh proof | Forced process termination | Delay |
|---|---|---|---|
| Paper | 1792053447875 | 1792053448360 | 485 ms |
| Folia | 1792053482869 | 1792053483252 | 383 ms |
| Spigot | 1792066147180 | 1792066148082 | 902 ms |
| Purpur | 1792066147997 | 1792066148803 | 806 ms |

After restart, all four retained the exact saved home fields, committed nickname,
original first-join timestamp and at least the acknowledged playtime checkpoint.
The rejected home/name did not appear after either recovery login. Fresh cleanup
committed removal of only the test home and restoration of the original null
nickname. No production change was needed for these assertions to pass.

All four final server processes stopped cleanly with exit 0 and native saves;
PostgreSQL remained stopped. All five test listeners are closed. Read-only
verification again passed **24/24 SQLite integrity/foreign-key checks**, with no
pending sales, temporary SQL fault triggers or installed/remapped test addon.
The two economy fixture balances remain 1000 per platform and saved seller
inventories remain empty; exact historical sale-credit checks remain unchanged.

Saved final doctor/debug snapshots show zero active async work, storage-admin
admission, teleports, retained teleport chunks and pending TPA, with no queued
storage writes. Final clean-session profile-save maxima were 45.86 ms Paper,
38.36 ms Folia, 71.33 ms Spigot and 42.34 ms Purpur. These are small local test
observations, not network-capacity or long-duration memory guarantees. The earlier
injected-failure sessions remain separately archived and are not erased by the
clean restart. Example salt/authentication/migration warnings remain documented
in the earlier verification; production owners must resolve them appropriately.

## Expected failures are retained

The injected access-denied storage exceptions and deliberate connection resets
are expected evidence. This is not described as a zero-error server run. The
production failure handling is exercised without changing the tested JAR.
The Windows helper/parser and Node script syntax were checked before native use;
an initial shell parser-check invocation needed its diagnostic variables initialized,
not a production code change. Full logs are kept rather than filtering faults out.

## Remaining limitations

All 20 native stage logs (five stages on each platform) passed their expected
completion checks without a failed stage or abandoned lock. New Node/PowerShell
tool syntax checks passed; all 85 local references in eight updated guides resolve.
All 345 enumerated production build inputs still match the tested build mirror,
and the public JAR checksum is unchanged. The dated test-tool/documentation
snapshot is retained privately alongside the manifests and full backups.

This verifies the named file-replacement rejection and abrupt process stop **after
acknowledged commits**. It does not simulate physical power loss, every instruction
boundary, independent native/plugin restores, storage corruption/full disks,
network filesystems or directory-fsync guarantees. Session elapsed time since the
last durable checkpoint remains bounded loss. Full version/feature/GUI, live
integrations, representative Spigot fresh generation/I/O, Pterodactyl relaunch,
rendered visuals/audio and sustained memory/capacity gates remain
[explicitly open](RELEASE_GATES.md). No universal no-leak/no-defect guarantee.
