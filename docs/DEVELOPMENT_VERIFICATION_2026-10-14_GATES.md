# 0.2.10 release-gate checkpoint — October 14, 2026

This is a development checkpoint, not universal production certification. Build
and functional acceptance ran October 9; final packaging/cleanup ran October 14.
Earlier artifacts and their evidence have not been relabeled.

## Exact artifact

- Public filename: `EssentialsDX-0.2.10.jar`; metadata: `0.2.10-SNAPSHOT`.
- Size: 15,770,569 bytes.
- SHA-256: `ebb63a9a11ce0fb93685d6a97647c682c269a24ebe5fad5496d39c300819373e`.
- Full Gradle test/obfuscation verification: 715 tests, 714 passed, zero failures
  or errors, one optional PostgreSQL integration skip; 111 XML suites retained.
- 259 implementation classes renamed; independent API consumer compiled against
  the final obfuscated JAR and Spigot API only, including asynchronous location setters.
- 117 canonical commands, 200 declared permission nodes, 27 modules, 60 YAML resources.
- Resources and license notices retained; no source, mappings, databases, credentials
  or native test addon included. Obfuscation cannot prevent decompilation or establish a PIN lock.

The production change is corrected sell-menu guidance/configuration commentary:
normal clicks select previews; native items stay with the player until confirmation.
The previous shortcut warning incorrectly recommended dragging/depositing items.
Existing customized `messages.yml` needs a manual `economy.sell-use-drag` update,
along with customized sell lore. Existing owner configurations are not overwritten.
All 2,179 `.class` entries are byte-identical to 0.2.9, with none added or removed.
That comparison does **not** relabel old native observations as current-artifact tests.

## Native environment

Authorized disposable loopback servers on Windows 11; Java 21.0.12.1; Minecraft
1.21.11 protocol clients. No live hosting panel or real-player account was changed.

| Fixture | Server | Heap | Integrations during acceptance |
|---|---|---|---|
| Folia, port 25580 | Build 14, `529aabc`, two target region workers | 256–1200 MB | LuckPerms 5.5.87; VaultUnlocked 2.20.1 (metadata `Vault`) |
| Purpur, port 25584 | Build 2568, `f57bd86` | 256–1000 MB | Built-in economy; no external bridge/provider |

Economy storage was EssentialsDX's built-in SQLite. VaultUnlocked is a bridge,
not an external balance provider. Actual external-provider recovery was not tested.

## Real contextual LuckPerms on Folia — passed

A non-OP actor and target more than 2,000 blocks apart used real LuckPerms nodes,
not mocked permission results. The private fixture addon asserted entity ownership
before player/provider operations and was restricted to the explicit local test
world container, IP/port and existing named OP controller. It is never distributed.

- Base denial and allowed cross-region healing passed.
- Queued `.others` revocation denied heal, feed, fly, god, speed, ping, four
  game-mode shortcuts, walkspeed, flyspeed and clearinventory. Target health,
  food, inventory, mode, flight and speeds remained unchanged; no denied speed write.
- A world-scoped `.others` grant allowed Overworld targeting, denied it after an
  actual Nether teleport, and allowed it on return, without wildcard/OP grants.
- With SQLite intentionally locked, revocation during an admitted speed save
  prevented runtime application. The already-authorized preference committed,
  with explicit **saved but not applied** feedback. This is not transaction rollback.
- Controlled permission nodes, target state, actor location/invulnerability and
  temporary speed preferences were restored; base denial was rechecked.

Evidence: `private/acceptance-20261009-gates/native/real-permissions-1791539151600.jsonl`
and the preserved Folia acceptance log. Both worker thread names occur in callbacks.
God-mode denial is evidenced by authorization feedback, not a damage experiment:
the fixture target was invulnerable against unrelated mob damage.
Provider changes after authorization still cannot be atomic with dispatch/SQL;
every staff workflow, role plugin and post-authorization race remains unproven.

## Sales and Purpur regressions — passed within scope

Final-JAR sale edge checks passed on Folia and Purpur:

- All 36 inventory slots full: four custom-named/lore diamonds, four ordinary
  diamonds and 2,176 unpriced barriers.
- Shift/hotbar/collection shortcuts did not move items; the corrected warning
  was observed. Custom stacks were not selected for sale.
- Disconnect with selected previews retained inventory/metadata and unchanged SQL.
- Changing a selected stack caused rejection without credit.
- Rapid double-confirmation produced one 400 credit and one completed transaction;
  custom/unpriced items remained and `/sellall` did not sell them.
- Test inventories were cleared and original balances restored.

This is **not** every native crash instant, physical power loss, mismatched manual
restore or external-provider recovery. The [0.2.9 instrumented interruption](DEVELOPMENT_VERIFICATION_2026-10-09_RELIABILITY.md)
remains separately identified historical evidence.

Purpur additionally passed maintenance/IP login/audit, ordered kit rewards/reconnect,
nickname/home durability, exact 123.45 payments both directions, rapid hand-sale
duplicate protection, all six native workstation screens, home create/teleport/delete,
reviewed admin module disable/enable and Overworld/Nether/End RTP. Clients stayed
connected ten seconds after arrival. These RTP checks used an OP account and do
not independently prove a five-second warm-up. Protocol menus are not rendered visuals/audio.

## Complete default-denial matrix — passed

Each final-JAR fixture passed 268 requests: 117 canonical commands plus 17 unique
aliases, in ordinary and EssentialsDX-namespaced forms. The non-OP account had no
controlled command grants and no unauthorized GUI opened. A repeat explicitly
required the account to remain alive. Logs:

- `all-command-denials-25580-1791539334732.jsonl`
- `all-command-denials-25584-1791539345339.jsonl`

This proves default denial in these fixtures, **not** every successful argument,
subpermission, GUI action or failure recovery. Logs reside in the private native evidence folder.

## Five-minute regional workload — passed, not a capacity benchmark

Four existing OP test accounts were stationary more than 512 blocks apart, cycling
balance, one-unit circular payments and next-region healing every two seconds.
149 rounds produced 596 commands: 200 balances, 200 payments, 196 heals. Expected
replies matched exactly, including 200 incoming-payment notices; no disconnects,
unexpected replies or client errors during the timed window. Both Folia region
workers were observed. The non-OP denial matrix ran concurrently as a fifth client.
Hardware: shared i7-1165G7 laptop, four physical/eight logical cores, not a dedicated host.

Evidence: `soak-25580-1791539275412.jsonl`; `analyze-soak.cjs` independently passed.
The 330-second JFR recording covers startup of the clients and most, **not all**,
of the timed workload: 09:48:07–09:53:37 UTC; workload 09:49:14–09:54:16 UTC.
Whole-JVM after-GC heap samples ranged 538.9–570.2 MiB (first 559.2, last 539.7);
11 GC events, maximum recorded GC pause 30.16 ms. These numbers are not plugin-only
memory, a leak proof, full regional tick-latency analysis or a large-network benchmark.

## Cleanup and persistence

On October 14, both fixtures were already stopped; the prior active sessions had
not recorded final clean shutdowns. Do not interpret the gap as monitored uptime.
Read-only verification found 12/12 SQLite integrity checks OK, no pending sales,
seller native inventory empty and seller/recipient balances 1000 on both fixtures.
Completed historical sale rows each had a matching exact deposit transaction
(20 Folia, six Purpur). Temporary fixture addons/JARs were moved to private archives
recoverably, and pre-test messages, kit definitions/rewards and server settings restored.
Both final-JAR fixtures then rebooted with the test addons removed, passed
`/edx doctor` and `/edx debug`, and stopped cleanly (Java exit 0). No queued work,
retained teleport chunks or pending TPA appeared in those diagnostics. Final logs
are `folia-0.2.10-final-shutdown-20261014.log` and its Purpur counterpart.
Fixture listeners were absent and 12/12 database integrity checks, native inventory
and restored economy balances passed again after stop. The public JAR's checksum
and independent API compile passed; 335 source/build archive files matched and
75 local documentation links resolved.

These fixtures intentionally use offline mode on loopback only. Final startup
warnings remain documented: Folia initialized legacy material support; the restored
Purpur fixture's `modules/moderation/config.yml` uses an example `ip-hash-salt`.
Owners must set a private salt of at least 16 characters before production.
Diagnostic commands executing successfully does not mean every warning is resolved.

## Failed attempts retained, not counted as passes

An initial helper consumed armed commands using incorrect reference equality;
the helper was fixed. Peaceful regeneration changed an assertion; permission tests
used normal difficulty and protected accounts. Fast requests hit ordinary spam
limits; harness pacing was corrected without loosening server limits. A dead actor
could not complete the context teleport; a mob killed a sale fixture, invalidating
inventory assertions. Repeats respawned accounts and asserted liveness; sale tests
used peaceful difficulty. Partial preparation now also gets failure cleanup.
A console-less diagnostic boot was stopped cleanly by the existing local controller.
Failed logs remain archived; none of those failed runs is counted as a pass.

## Still open

Spigot fresh generation and representative pregenerated Nether/End acceptance;
all intermediate sale/inventory/crash/restore boundaries; full requested
Folia/Paper/Purpur/Spigot 1.21.11–26.2 command/GUI acceptance; actual PostgreSQL
and live integrations/Discord delivery; Pterodactyl relaunch; rendered visuals,
listened audio, long-duration failure/memory tests and representative network capacity.
Built-in-only deployment does not need an external economy provider, but external
provider compatibility is not certified here. See [remaining release gates](RELEASE_GATES.md).
No universal readiness, zero-leak, no-possible-security-defect or exactly-once
arbitrary-command promise is made.
