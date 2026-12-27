# EssentialsDX 0.3.3 — feature-wide audit and debug

October 19, 2026. **Not bug-free or production-certified.** This audit found new
reproducible defects in the current release despite its existing suite passing.
Production Java/resources and the public JAR were not changed by this audit.
The new reproduction tests live separately under the private audit directory;
their failing expectations are retained, not removed or relabelled as passes.

## Identity and scope

- Public artifact: `dist/development-20261019-warp-consistency/EssentialsDX-0.3.3.jar`.
- Metadata: `0.3.3-SNAPSHOT`, Java 21; 15,818,650 bytes.
- SHA-256: `26a2ceb007282e572d9e7ea8b9d3d8430d7e0b08f31059da5b3aff67e698834d`.
- All **364** frozen source/resource/build inputs match both the current tree and
  the tested build mirror. No fixes are hidden in an untested replacement JAR.
- Inventory: **156 production Java files**, 24,406 physical source lines,
  **117 canonical commands**, **27 gated modules**, **61 YAML resources**.
- Feature-wide entry-point/configuration/permission/scheduler/storage review,
  complete existing automated-suite rerun, coverage analysis and independent
  targeted reproductions. This is **not** a claim that every source line, command
  argument, recipe, GUI gesture, concurrency interleaving or dependency was proven safe.

The [all-command inventory](COMMAND_AUDIT_0_3_3.md) accounts for every canonical
binding, including its module, source entry point, aliases and measured baseline
entry-method coverage. All passed the shared routing/permission/switch tests;
those tests deliberately mock the handlers and are not feature-success tests.

## Confirmed findings — still open

### F1 · High · Vanish bypass revocation leaves the player visible

Source: [VanishListener](../src/main/java/com/dravorax/essentialsdx/listener/VanishListener.java)
and [VanishVisibility](../src/main/java/com/dravorax/essentialsdx/user/VanishVisibility.java).

Reproduction on the exact JAR, **Paper and Folia 1.21.11**:

1. Two disposable OP clients join; one enables vanish.
2. The other remains able to see the vanished account, as permitted by the staff bypass.
3. Console removes that viewer's OP access, removing the default-OP
   `essentialsdx.vanish.see` permission.
4. The viewer still has the vanished UUID in its actual protocol player list;
   no removal packet is received during the observation window.

Visibility refreshes occur on joins/toggles/module retirement, but the active
indicator path does not reconcile an existing viewer's changed bypass permission.
The source explains why this can outlast the observed 2.5-second window until
another refresh event occurs. This is a visibility/privacy defect, not permission
to execute staff commands. A real LuckPerms revocation was not substituted for
the fresh native OP/de-OP reproduction in this audit.

Repair: an owner-thread-safe, bounded permission/visibility invalidation strategy,
including grant/revocation controls and existing-viewer regression tests. Do not
call every viewer's permission provider from another Folia region.

### F2 · Medium · `/spectate off` throws outside spectator mode

Source: [StaffCommands.spectate](../src/main/java/com/dravorax/essentialsdx/command/StaffCommands.java).
Native **Paper and Folia 1.21.11** both reproduced
`IllegalArgumentException: Player must be in spectator mode` after `/gms` then
`/spectate off`. The no-argument branch has the same unconditional native call.
The registry catches the exception and prints an error reference; the server does
not crash, but the requested command fails.

Repair: handle the already-off state before calling `setSpectatorTarget`, and
define/test whether a real spectate session restores its previous game mode.

### F3 · Medium · `/namecolor` accepts non-colours and persists control text

Source: [NicknameCommands.nameColor](../src/main/java/com/dravorax/essentialsdx/command/NicknameCommands.java).
The word regex accepts `definitelynotacolor` and MiniMessage tags such as `newline`.
MiniMessage is lenient; unknown tags do not reliably throw the exception used as
the validator. Both native platforms acknowledge these inputs as successful.
The independent real-parser probe confirms that `newline` reaches
`nicknameDurably` as a literal newline followed by the name. This is not just an
incorrect success message: unsuitable text reaches the save boundary.

Repair: resolve only actual named/hex colours, reject control characters and
non-colour tags, and retain a valid-aqua positive control.

### F4 · Medium · `allow-rgb: false` can be bypassed with legacy hex syntax

Sources: [NicknameCommands.nick](../src/main/java/com/dravorax/essentialsdx/command/NicknameCommands.java)
and [MessageService.legacyUserInput](../src/main/java/com/dravorax/essentialsdx/messaging/MessageService.java).
With nickname formatting/legacy colours allowed but RGB disabled,
`&x&f&f&0&0&0&0Alice` still reaches the save boundary as
`§x§f§f§0§0§0§0Alice`. The RGB precheck only detects `#rrggbb`; the subsequent
legacy parser accepts the alternative syntax. The `#ff0000` negative control is
correctly rejected. This is a reproducible configuration-policy bypass, not a
command-permission or operator escalation.

Repair: apply colour policy to parsed formatting, or consistently validate every
supported legacy/RGB representation before saving.

### F5 · Medium · Disabling Utility does not disable existing god protection

Sources: [CoreListener.onDamage](../src/main/java/com/dravorax/essentialsdx/listener/CoreListener.java)
and [UserStateService](../src/main/java/com/dravorax/essentialsdx/user/UserStateService.java).
The independent probe sets `modules/utility/config.yml -> enabled: false` with an
existing god flag. `onDamage` still cancels damage: it checks only the retained
flag, not the module's live state. Disabling the module blocks `/god`, so the
affected player also cannot use that command to turn it off while disabled.
This result is a direct production-listener probe, not a new native damage test.

Repair: define and enforce module retirement semantics for already-active effects.
Do not simply require a recipient's own god permission: staff may legitimately
grant the effect to another player.

### F6 · Medium · Curated warp discovery is ignored by the chat-mode list

Source: [DestinationCommands.listWarps](../src/main/java/com/dravorax/essentialsdx/command/DestinationCommands.java).
Set `modules/warps/menu.yml -> show-unlisted: false`, leave the destination absent
from its curated section, and disable `open-menu-when-no-name`. `/warps` still
prints that unlisted saved ID. Both native platforms and the independent probe
reproduce this. The no-argument chat-mode `/warp` uses the same incomplete filter
and can auto-select a sole unlisted destination.

Destination permission/enabled checks remain; this is a discovery inconsistency,
not an authentication bypass. A player knowing an otherwise permitted unlisted
ID is intentionally still allowed to type it.

Repair: use the same listed/allowed discovery policy for chat lists and automatic
selection as the menu and regular completion. Preserve staff management access.

### F7 · Medium · Hub WARP mode ignores its documented module dependency

Sources: [HubCommands](../src/main/java/com/dravorax/essentialsdx/command/HubCommands.java)
and [hub configuration](../src/main/resources/modules/hub/config.yml).
The configuration explicitly says the warp module must remain enabled for WARP
mode. The handler still resolves and requests that saved warp with Warps disabled.
The teleport's reason is `hub`, so its shared guard checks Hub, not Warps.
The independent handler probe exercises the disabled dependency with an enabled
positive control; no native proxy or cross-server test is claimed.

Repair: enforce the documented dependency through the deferred travel guard, or
explicitly redesign/document Hub as an independent destination authority. Decide
destination-specific permission semantics too; do not silently assume them.

## Other risks and product boundaries — not counted as confirmed bugs

- **R1 · Mute scope:** a durably temp-muted account still sends `/msg` on both native
  fixtures. `prevent-muted-chat` currently governs public chat; Messaging has no
  punishment-service check. Decide whether mutes should also block `/msg`/`reply`
  and other channels, then document/configure/test that policy. The current result
  is a confirmed behavior but not proof that the documented public-chat setting
  promised a universal communication ban.
- **R2 · Retention/capacity:** `removeEphemeral` keeps previous locations, ignore
  lists and god flags. A 1,000-disconnected-UUID characterization confirms retention.
  These collections have no eviction bound; profiles/locations and moderation
  history also cache historical data. Profiles use whole-file snapshots and
  linear name lookup. This establishes growth/work proportional to retained data,
  not a measured leak rate or a demonstrated out-of-memory failure. No massive-
  network capacity claim is justified by short runs.
- **R3 · Optional PlaceholderAPI ownership:** cross-player `/nick` expands target
  placeholders before its target-owner dispatch. A third-party expansion may read
  target-owned state from the actor's Folia region. This is a source-level
  integration hazard, not a reproduced failure of a supplied expansion. Test with
  the actual expansion or move evaluation into a safe target-owner workflow.
- **R4 · Module resource isolation:** most switches gate commands/listeners, not
  lazy backend initialization. Startup still opens kit/moderation/speed/login
  stores and installs several timers/workers even for disabled features. Corrupt
  required storage can disable the complete plugin. This fail-closed behavior
  protects data but is not independent module resource unloading.
- **R5 · Deliberate Folia restrictions:** `/near`, cross-player live inventory/
  ender-chest views and spectator attachment remain restricted. They must not be
  marketed as full feature parity merely because `folia-supported: true` loads.
- **R6 · Disabled command ownership:** the Hub config says disabling it releases
  `/hub` for another plugin. Production installation still registers the command
  and rejects it through a module gate; command-map ownership is not unregistered.
  At minimum that configuration explanation needs correction.
- **R7 · External commands/providers:** sudo and trusted kit command rewards cannot
  guarantee downstream plugin Folia safety or exactly-once external effects.
  Vault/VaultUnlocked provider recovery remains provider-dependent; the user's
  built-in-only deployment does not require a new external economy provider.

## Test evidence from this audit

The existing suite was rerun with `--rerun-tasks`, Java 21 and actual isolated
loopback PostgreSQL enabled: **1,330 tests / 131 suites**, **zero failures, errors
or skips**, in 9m 14s. Configuration/resource/permission contracts, storage and
crash fixtures, kits/rewards, travel, moderation/cases/outbox and GUI regressions
are included. Compiler deprecation/test-fixture warnings are not runtime passes
or new product bugs.

The first independent probe phase ran **8 tests: 3 passed, 5 failed, 0 errors,
0 skips**. Failures assert missing behavior in F3–F6; two are separate F3 inputs.
Controls confirm valid aqua and prohibited hash-hex handling; the retention test
characterizes R2. A separately recorded expanded phase adds the Hub dependency
and its positive control: **10 tests: 4 passed, 6 failed, 0 errors, 0 skips**.
Its additional failure reproduces F7. These results are not folded into a
misleading green baseline total.

Fresh **Paper 1.21.11-132@c5eb079** and **Folia 1.21.11-14@529aabc** fixtures used
the exact public JAR, fresh plugin/player data, reused stopped terrain/binaries,
loopback binding and the built-in economy. Each completed **23 targeted checks**:
17 passing observations and six failed expectations. The six include two F3
variants plus the R1 mute-policy observation; they are not six independent new
native bugs. Both servers exited cleanly with code 0; **clean shutdown is not an
overall feature PASS**.

Item commands are labelled **no-runtime-exception smoke checks**, not proof that
all item metadata, overflow, enchantment or permission outcomes are correct.
Opening Help/Homes/Warps/Kits/History proves protocol menu opening, not rendered
appearance or every button. The preliminary Paper attempt sent reload confirmation
before asynchronous preview finished; it retained three findings, then timed out.
That harness sequencing error was corrected by waiting for actual review completion;
the fresh Paper/Folia runs then completed. Preliminary evidence is preserved.

The preceding same-JAR four-platform 24-group owner/warp/LuckPerms and database
results remain [separately recorded](DEVELOPMENT_VERIFICATION_2026-10-19_WARP_CONSISTENCY.md).
They were not rerun or silently relabelled as this audit's new full-feature checks.

### Coverage is not acceptance

| Baseline JaCoCo measure | Covered / total | Coverage |
|---|---:|---:|
| Executable lines | 9,260 / 14,319 | 64.67% |
| Branches | 5,326 / 10,119 | 52.63% |
| Methods | 1,802 / 2,960 | 60.88% |

85 of the 117 command rows have no executed baseline **entry-method** lines;
several rows share handlers. This does not mean 85 missing commands or no tests
of their downstream services. It does explain why a green routing matrix cannot
certify the whole command surface. Native tests are outside this coverage report.
For example, `ItemCommands` has 9.73% line coverage, Utility 13.48%, KitService
66.06%, KitMenuController 63.82%, SqlSaleCoordinator 95.92%, ConfigurationManager
89.36%, LocationRepository 87.56% and DefaultRtpService 83.90%. Punish-menu
implementation has no executed baseline lines; policy/service tests are separate.

## All module families — review and evidence boundary

No row below means every feature/state was successfully played through.
"Baseline" means the rerun suites named here, with source inspection of the
relevant handler/service/listener boundary; consult the command inventory too.

| Family | Reviewed paths / baseline evidence | Current caution |
|---|---|---|
| Core / setup / admin / reload | Command registry/installers, reviewed snapshots, backups, grouped file journal; ConfigurationManager/OwnerWorkflow/Setup/permissions tests | New native console reload completes after preview. Existing owner-GUI checks remain separately scoped. |
| Teleport / TPA / back / tpaauto | Coordinator/operation/presentation, identity/expiry, request consent, combat/cancel paths; Teleport/DefaultTpa/TpaAuto suites | No new complete terrain or cross-region consent matrix; retained back state R2. |
| RTP | Destination selection, chunk leases/ownership, deadlines/admission/cooldown, safety surfaces, diagnostics; RTP/SafetyValidator suites | Spigot fresh generation remains a known guarded capability limit; no new RTP terrain/load run here. |
| Homes | Durable create/delete/rename, limits/world checks, dashboard review/owner/revision gates; Home/Location/HomeMenu suites | Native browser opens; not every dashboard action repeated in this audit. |
| Warps | Durable CRUD/import/listeners, destination gates, completion, selectors; WarpSuggestions/DurableDestination/Travel suites | F6 text-mode listing. |
| Spawn | Regular/first spawn, durable save, first/returning join placement and module gate | Existing source/command/storage tests; native first/returning-join placement not newly certified. |
| Messaging | Message/reply/ignore, vanish visibility, recipient-owner presentation and social-spy gates | No baseline execution of MessagingCommands; native R1, queued-recipient state policy still needs definition. |
| Utility | Heal/feed/flight/god, targeting, modes, clearing, health/location utilities, restart integration | F5; low direct-handler coverage; Folia cross-entity restrictions stay explicit. |
| Workstations | Six real server-owned menus, title adapter, owner scheduling, world/permission gates; Workstation suites | All recipes, cost/return edges and actual client rendering not repeated here. |
| Items | Give/item/more/hat/repair/enchant/unenchant/name/lore/book/skull, bounded inputs/lookup/formatting | Fresh smoke subset only; very low direct-handler baseline coverage. |
| Kits | Catalog/capture, copy editor, preview, equipment, overflow, paid grant/upgrade, durable intents/review, trusted rewards; KitCatalog/Items/Service/Menu/Ledger/Rewards suites | Browser opens; no new full native paid-kit/editor/crash matrix; 66.06% KitService line coverage is not full acceptance. |
| Signs | Closed actions, create/break/use permissions, protection-event finalization, cooldowns, owner callbacks; SignsListener/SignAction suites | No fresh physical-sign or WorldGuard installation test. |
| Discord | Strict webhook endpoint, bounded public queue, durable moderation/case outbox, retries/retention; Discord/Outbox suites | No live webhook/channel used; public presence/chat intentionally memory-only. |
| Economy | Exact-decimal SQL ledger, payments, sale intents/receipts/reconciliation, leaderboards/admin recovery; all Economy/SQL suites plus PostgreSQL | No fresh native forced-crash matrix on this audit; existing exact-artifact/historical scope remains explicit. |
| Moderation / cases | Role/action/duration/evidence/escalation/revocation/archive gates, durable records, case editing/audit/outbox; Punishment/History/Case suites | Native tempmute commits but R1 remains; Punish GUI action implementation coverage incomplete. Jail is an in-place movement/teleport restriction, not a configured jail-location facility. |
| Staff | Staff chat/spy permissions/redaction, target-owner sudo/inspect, spectator path; Staff/Deferred/PrivilegedView suites | F2; downstream commands may have their own restrictions. |
| Vanish | Canonical flags, hide/reveal joins/toggles, module retirement, interaction/indicator paths; VanishLifecycle suite | F1 on native permission removal. This specific case was absent from the green baseline. |
| Player | Seen/lastseen/firstjoin/playtime, list/help/motd/rules, profiles and playtime checkpoints; Profile/Player helper tests | Native Help opens; low PlayerCommands coverage and no complete help-entry/disabled-module client review. |
| Nicknames | Durable saves, display/tab application, formatting policies, realname privacy, glow ownership; Nickname/RealName/Glow tests | F3/F4 and optional expansion risk R3. |
| AFK | Manual state, activity events, owner-rechecked idle marking, vanish-aware announcements; AFK suite | No fresh long-idle native activity matrix. |
| Join/quit | First/returning profile changes, sounds/tutorial/welcome, silent/vanish messages and spawn routing | Native logins succeed; rendered/audio and every rank/presence configuration not certified. |
| Announcements | Multiline groups, independent deadlines, title/actionbar/chat modes, audience gates; Announcement suite | No live audiovisual acceptance. |
| Countdown | Single run, timing/cancel, audience, owner presentation; Countdown suite | Presentation-only; not a server restart. No native audio review. |
| Hub | Spawn/warp/proxy selection and shared travel presentation | F7 plus R6 documentation discrepancy; no live proxy. |
| Network | Allowed backend names, Connect payload, suggestion bounds | Source reviewed; no baseline execution of NetworkCommands and no actual Velocity/Bungee backend. |
| Anti-abuse | Root canonicalization, command/chat/message/request windows, advertising/repeats/login restrictions and cleanup; AntiAbuse/WindowRateLimiter suites | Not a raw-packet firewall or proof against arbitrary external crash commands; async-provider compatibility not universal. |
| Maintenance | Durable name/UUID allowlists, prelogin/join guards, self-lockout prevention, independent config grants; Access suites | Existing 0.3.3 native IGN acceptance retained; not a new full matrix here. |
| IP bans | HMAC address policy, role/duration/source capture, durable audit/revocation/cache; Access suites | Proxy/shared-IP effects remain operator responsibilities; no real proxy deployment. |

Migration, public APIs, diagnostics/support-report allowlists, scheduler shutdown,
SQL/file recovery and optional integrations were considered across those rows.
There is no verified MultiRegionDX adapter or blanket claim for every plugin
named in the original wish list.

## Security, memory and performance conclusion

The source search and caller review found no hidden `setOp` path, shell/process
launcher, remote-code download or secret command channel. The identified command
dispatches are the explicit sudo/trusted-kit-reward features. The explicit HTTP
client is the configured outbound Discord workflow; skin URLs are constrained
texture references. Bukkit profile/name lookup can also make server-managed
network requests. This
is **not** an independent audit of every shaded dependency/native binary, a CVE
scan, or proof that a backdoor cannot exist anywhere in the environment.

Bounded admission, cached event-time moderation, exact-decimal transactions,
commit-before-success storage and chunk ownership checks are meaningful strengths.
They do not overcome R2/R4 or establish a player-count limit. No new heap-retention,
JFR/spark sustained multiplayer profile, large-history benchmark or long soak was
run. Do not claim "no memory leaks" or "massive-network ready" from these results.

Still not certified: the complete Folia/Paper/Purpur/Spigot 1.21.11–26.2 matrix,
all commands/actions/failure states, actual Pterodactyl relaunch, rendered Minecraft
visuals/audible sounds, every integration or every crash boundary. Those are
existing finite [acceptance categories](RELEASE_GATES.md), not seven new vague gates.

## Recommended order and handoff

1. Fix F1's stale visibility and test existing viewers under real permission changes.
2. Fix F2/F3/F4, retaining their negative and valid-input controls.
3. Fix F5 and define active-effect retirement explicitly.
4. Apply one consistent warp-discovery policy for F6; resolve F7's Hub dependency.
5. Decide the R1 communication policy and R2/R4 retention/resource strategy.
6. Expand the concrete per-command/GUI acceptance inventory, especially the low-
   coverage families; then proportionately rerun the changed paths and package a
   new exact artifact. Do not merely increase routing-test counts.

Audit artifacts are under `private/audit-20261019-full-feature/`: baseline logs,
131-suite XML/HTML, JaCoCo XML/HTML, source inventory/hashes, independent red tests,
native packet/server logs and results. Earlier evidence remains intact. No live
server, credentials, player data or published JAR was altered by this audit.
