# Native home/profile durability acceptance

Private disposable Windows fixtures only; never run against a live server. These
tools are not part of the plugin JAR. No production fault hook or test addon is
needed. The current checkpoint is the exact 0.2.13 artifact, not a new build.

Prerequisites: fixed loopback 1.21.11 Paper/Folia/Spigot/Purpur fixtures, existing
OP DXAudit, unchanged candidate checksum, no `edx_dur_*` test homes or existing
DXAudit nickname. Back up full plugin and native player data while stopped.
Set `EDX_CLIENT_DEPENDENCIES` to the isolated protocol client's dependency folder;
set `EDX_POWERSHELL` to the absolute `pwsh.exe` used by this Windows test runtime.

1. With the chosen fixture stopped, run `native-file-durability.cjs prepare
   <platform> <unique-run>`. Preserve its manifest and every log.
2. Start the fixture. Verify its Java command line and loopback listener PID.
3. Start `force-file-durability.ps1 -Platform <platform> -Run <unique-run>
   -FixtureProcessId <verified-java-pid>` in a separate command session. It refuses
   stale proofs, other listener identities and incorrect artifact/file hashes.
4. Run `native-file-durability.cjs arm <platform> <unique-run>`. It commits a
   baseline home/name, then starts a hidden child PowerShell helper that opens
   only `data/locations.yml` and `data/profiles.yml` for reading with replacement
   denied. The files remain readable and their contents are not edited.
5. While the locks are held, the harness checks failed home creation, five-click
   reviewed rename, and nickname changes. It requires explicit failure responses,
   unchanged persisted homes/nickname and old live nickname resolution. Locks are
   released by explicit input, EOF or a 20-second failsafe; tests must finish the
   failure assertions before that failsafe, not pass after an accidental release.
6. After release, repeat the reviewed rename and nickname change. Require exactly
   one rename acknowledgement and saved values before writing fresh proof. Only
   then does the watcher abruptly terminate the exact disposable Java process.
7. Archive the injected-failure server log. Run `... checkpoint <platform> <run>`
   while stopped, then restart the same JAR and run `... verify <platform> <run>`.
   Verification covers two logins, live home GUI/cache, a native home teleport,
   applied nickname, preserved first-join identity and no rejected-state replay.
   It removes only the named test home and resets the original null nickname.
8. Stop cleanly, run `... finish <platform> <run>`, archive logs, and run the
   normal stopped-fixture economy/database integrity checks.

Injected access-denied storage stack traces and connection resets during deliberate
process termination are expected evidence, not zero-error runs. A failed/partial
test must be inspected and cleaned up explicitly; do not delete manifests, replace
whole databases, grant OP or silently reset unrelated player data to force a pass.

This checks atomic-replacement failure and process interruption **after confirmed
commits**. It does not simulate physical power loss, every instruction boundary,
filesystem corruption, a lost disk cache, independently restored backups, a full
version matrix, rendered-client visuals or large-network capacity. Session playtime
since the most recent durable checkpoint remains documented bounded loss.
