# Signs and Discord extension review

Review date: 9 September 2026. Scope: the new Signs and outbound Discord modules,
their configuration/permission integration, and the available automated evidence.
This is a focused review, not a security certification or a full-plugin Folia audit.

## Findings and changes

- **Discord diagnostics were unreachable.** `DiscordBridge.diagnostics()` existed
  but no command displayed its counters. `/edx debug` and `/edx performance` now
  include the aggregate bridge snapshot. Reading it does not initialize a worker,
  send a request, reveal a webhook, or expose message text. Two command-level
  regression tests cover display and the performance-permission gate; both passed
  in the final integrated 272-test run recorded in [MODULES_RELEASE.md](MODULES_RELEASE.md).
- **Permission metadata contradicted behavior.** The relay permission description
  said it covered join/quit. It now correctly describes public chat only. Presence
  relays require their explicit module event switches and suppression checks.
- **Reload lifecycle wording was too strong.** Reload prevents an old queue from
  starting another request, but queue replacement/worker closure is lazy on the
  next observed event. With no subsequent events, an idle worker can remain until
  shutdown. The module configuration and Discord guide now explain this behavior,
  including the inability to recall an already in-flight request.
- **Old Signs test output was stale.** An earlier isolated XML report contained
  a failing mock-world lookup and fewer tests than the current source. It was not
  accepted as proof of the current implementation. A new run of the source-matched
  isolated mirror passed all 18 Signs tests and supersedes that report.

No arbitrary command-text execution, console escalation, or synchronous HTTP on
a game/region thread was found in these reviewed modules. This statement is
limited to their source paths, not an assertion that every dependency or the
entire plugin is free of security defects.

## Evidence

| Scope | Evidence | Result |
| --- | --- | --- |
| Signs action parsing and listener behavior | Fresh isolated run, 9 September; Java 21; `test --tests 'com.dravorax.essentialsdx.signs.*' --rerun-tasks --no-build-cache` | 18 passed; no failures, errors, or skips |
| Discord settings, text handling, event snapshots, delivery queue | Existing 8 September isolated XML reports; all four production and four test Java files SHA-256 matched the reviewed source | 22 passed; no failures, errors, or skips |
| Admin diagnostics integration | Two command tests in final integrated build | Both passed |
| Native sign creation/use on Folia 1.21.11 | Final JAR; formatted/waxed sign, balance action, LuckPerms deny/restore and clean-restart persistence | Passed; broader platform/protection matrix remains unverified |
| Real Discord delivery | Only injected/mock transports; no real channel contacted | Owner-authorized acceptance still required |

The isolated mirrors were `C:/Users/ZenBook/.codex/tmp/essentialsdx-signs-work-20260908`
and `C:/Users/ZenBook/.codex/tmp/edx-discord-tests-20260908`. Test XML is under each
mirror's `build/test-results/test`. These focused runs do not replace the final
combined plugin build or native-server acceptance tests.

## Security and Folia boundaries

Signs use a closed action set, per-operation and per-type permissions, and only
this plugin's registered command with the clicking player as sender. Commands
retain their own ordinary permissions and feature checks. Creation commits on
the sign's region; execution rechecks permissions on the player's entity
scheduler. The implementation does not scan worlds or synchronously load chunks.
It respects cancelled interactions and protects marked signs from direct
explosion damage, but supporting blocks still need a protection plugin.

Discord is disabled by default and outbound-only. Canonical HTTPS Discord webhook
URLs are allowlisted, redirects are disabled, mentions/link embeds are suppressed,
and logs omit credentials and message contents. The bounded worker queue retains
immutable text; chat permission/name snapshots use the player's entity scheduler.
Delivery is best effort, not persistent evidence. Third-party private/local chat
routing must be verified before forwarding the legacy public chat event.

Mock scheduler tests support the intended ownership design; they do not prove
native Folia correctness, packet behavior, every protection-plugin interaction,
rendered visuals, or absence of long-duration resource leaks.

## Version-support distinction

EssentialsX's current official README lists 1.21.11, 26.1.2, and 26.2 among its
supported versions, alongside selected older releases. Its module documentation
also describes a substantially broader, bidirectional Discord suite. Neither is
evidence that EssentialsDX inherits those features or that version support.
[Official EssentialsX project](https://github.com/EssentialsX/Essentials),
[official module documentation](https://essentialsx.net/wiki/modules).

EssentialsDX currently compiles against Spigot API 1.21.11 and Java 21. Historical
pre-extension tests in `ENGINEERING_REPORT.md`/`AUDIT_REPORT.md` include 1.21.11
fixtures and startup checks on Paper 26.2 and Folia 26.1.2; those older results
must not be presented as complete acceptance of this new module build. Selected
newer-server startup results are not support for every intervening version,
1.8-era servers, standalone CraftBukkit, or 26.3. Paper's current documentation
lists Java 21 for 1.20–1.21.11 and Java 25 for 26.1+.
[Paper Java requirements](https://docs.papermc.io/paper/getting-started/).
