# EssentialsDX 0.3.3 — warp consistency

October 19, 2026. A focused continuation of the two warp limitations recorded in
0.3.2, not a claim that all production/version/load acceptance is complete.

## Exact artifact

- Filename: `EssentialsDX-0.3.3.jar`; metadata `0.3.3-SNAPSHOT`, Java 21.
- SHA-256: `26a2ceb007282e572d9e7ea8b9d3d8430d7e0b08f31059da5b3aff67e698834d`.
- Size: **15,818,650 bytes**; **272 renamed implementation classes**.
- Packaging verification preserves resources/notices/public entry points and
  rejects duplicate entries, packaged sources and private mappings.
- A three-class public home/warp API consumer compiles against this exact
  obfuscated artifact plus Spigot API, not the normal build's classes.
- Earlier public builds and their evidence are preserved. Obfuscation is not
  encryption or a guarantee that JVM code cannot be reverse engineered.
- This release's mapping is frozen with the private build so later compilation
  cannot discard its debugging information; it is never copied to the public JAR.

## Corrected limitations

| Finding | Correction |
| --- | --- |
| Bulk migration committed warps without refreshing open menus | Notify once after the complete durable import and cache publication. Preview/failed/no-op/home-only imports do not create false change notifications. Existing destinations still win. |
| Successful internal location loads could change data/order without notification | Compare values and key order before publication; notify after releasing the write lock. Unchanged/failed loads do not notify. Configuration reload still does not re-read live player/location files. |
| Regular warp completion advertised inaccessible names | The production installer now routes completion through current destination enabled/permission/listed gates. One request uses one YAML snapshot; no permission result is cached between requests. |
| Staff still need to manage hidden/disabled warps | `/delwarp` completion retains all saved IDs behind its separate command/module/permission gate. Extra arguments return no names. No new command or permission node is added. |
| Curated discovery repeated regex work per name | Replace trailing-dot regex processing with the direct normalized configuration-section path. No new repeating scan, entity traversal or database query is added. |

The existing open-view listener schedules each viewer on its owner and coalesces
changes. A bulk import emits one change signal for the group, not one per row.
Failed writes never publish the proposed library or trigger a success refresh.
Callbacks cannot turn a committed import into a failed storage result merely
because an unrelated view retired.

## Automated evidence

The pre-fix run executed 20 tests and reproduced **nine failing regression
assertions**. These failures remain in the red-phase evidence; they are not
relabelled as successful tests. The ordering-only load case was added afterward.

The focused green run passed **529 tests in seven suites**, zero failures/errors/
skips, covering installed command gates, warp completion, durable destinations,
location recovery, migration, shared travel selectors and owner workflows.
The final full run additionally includes the small equivalent-path regex cleanup.

The final full build passed **1,330 tests in 131 suites**, zero failures/errors/
skips, including the actual loopback PostgreSQL integration. Packaging and coverage
generation completed successfully. PostgreSQL was stopped before the native queue.
All four native runs passed on their first attempt, using the same exact JAR.
No unexpected EssentialsDX command/start/stop or linkage-error signatures were
found in the checked server logs. Results are retained in
`private/acceptance-20261019-warp-consistency/`.
Phase-specific logs/XML/HTML preserve preliminary results. The publication
verifier requires matching source/build inputs, successful exact-artifact native
results and the independent API compilation before copying a public JAR.

All **364 source/resource/build inputs** match the final build mirror. The public,
frozen private and tested native JARs have the SHA-256 recorded above. The frozen
private obfuscation mapping has SHA-256
`ce24013900a599c0d3f254aba0bb28fc1b90f42d429426b9849524a1ee4ea510`;
it is not distributed. `final-verification.json` records the source manifest,
build/test totals, native results and artifact identities. All four disposable
servers and PostgreSQL are stopped; `cleanup-status.json` confirms ports 25592–25595
and 55439 had no listeners after verification.

## Native acceptance results and boundaries

Fresh loopback-only **1.21.11** Folia/Paper/Purpur/Spigot fixtures reuse stopped
binaries/terrain without playerdata, stats, advancements or old plugin data.
They use the built-in economy and real cached **LuckPerms 5.5.87**, SHA-256
`09d07b68965717976d2bab2f8d10436676f7c68d90bf6d24628cc0e5228bf406`.
Only LuckPerms libraries are reused; its permissions/user storage is fresh YAML.
No private fixture helper is installed or bundled in the plugin.

The new checks preview/apply a disposable EssentialsX-format warp source while
another player keeps a warp menu open, compare the untouched source checksum,
query actual protocol completion responses for a non-op player, grant/revoke its
destination permission through LuckPerms, reload curated discovery through the
green GUI, and verify staff deletion completion retains all saved IDs.

Setup/admin switching, green/red reload, invalid-file retry, committed warp CRUD,
kit delivery, rapid-confirm sale accounting and IGN maintenance regressions remain
in the native workload. Six stopped core databases per platform must pass integrity
and foreign-key checks; the sale must end at exactly $300 without unresolved sales.
Native command-tree denial can preempt Bukkit's legacy permission-message field;
custom cached denial text is required on Spigot, not falsely claimed on every fork.

These are scoped behavior/packet checks, not rendered-client/audio review, a full
version/feature matrix, a new terrain/RTP stress run or a sustained capacity test.

| Exact artifact, Minecraft 1.21.11 + LuckPerms 5.5.87 | Assertion groups | Exit | Core database checks |
| --- | ---: | --- | --- |
| Folia | 24 passed | 0 | 6/6 passed |
| Paper | 24 passed | 0 | 6/6 passed |
| Purpur | 24 passed | 0 | 6/6 passed |
| Spigot | 24 passed | 0 | 6/6 passed |

Counts include grouped completion/accounting/integrity checks, not 24 independent
features or client-rendered views. Successful fixtures preserve the imported source
file's checksum and finish with the exact $300 sale balance, no unresolved sales,
maintenance OFF and only `dxpersistent` left in the SQL name allowlist.

## Owner upgrade notes

Back up the plugin and matching native player data, stop, replace the JAR and keep
existing configurations. No schema migration/new permission grant is required.
`modules/warps/menu.yml` preserves custom materials, lore, layout and small caps.

Regular `/warp` completion includes only listed, enabled, permitted destinations.
`show-unlisted: false` curates discovery, not travel authority for a player who
already knows an otherwise permitted ID. `hide-locked: false` may show grey locked
GUI cards but does not advertise inaccessible IDs in regular completion. Staff
deletion access remains separately privileged. Names are not authentication secrets;
third-party plugins using the raw library API must enforce their own viewer policy.

See the [owner guide](OWNER_WORKFLOWS_0_3_2.md), [configuration guide](CONFIGURATION.md)
and finite [release checklist](RELEASE_GATES.md). Previously recorded broad gates
remain separate; this continuation does not invent a new general acceptance gate.
