# EssentialsDX 0.4.3-beta.1 — November audit repairs

This beta addresses B1–B11 from the [0.4.2 audit](FULL_AUDIT_2026-11-06.md).
The audit remains the record of how the previous JARs behaved. No new permission
nodes or storage schema changes are required for these repairs.

| Finding | Behavior in the beta |
| --- | --- |
| B1 — Freeze and teleport | With `prevent-frozen-movement: true`, freeze blocks walking, EssentialsDX travel and cancellable Bukkit teleport and portal events. EssentialsDX checks the restriction at admission and immediately before movement. Direct EssentialsDX `/hub` and `/server` proxy handoffs check it too. |
| B2 — Writable books | `/book title` and `/book author` save draft data on writable books. Signing converts the metadata for the correct item type, and unsigning restores the draft. Separate stacks before converting. |
| B3 — Kit reward order | An ineligible reward stays pending without taking a dispatch reservation. The same bounded scan continues to later eligible rewards. Restoring access permits a later delivery attempt for the skipped reward. |
| B4 — Private messages | The recipient's owner rechecks ignore and messaging settings at delivery. Reply state, the sender's confirmation and social-spy copies follow successful delivery. |
| B5 — Delayed balance results | The actor's owner rechecks access before sending a delayed balance result, including `.balance.others` when a target was named. Already committed transactions still report their outcome. |
| B6 — Automatic join spawn | Delayed and preparing teleports cancel if the reviewed configuration revision or selected spawn changes. Integrated worker arrivals stay under MultiRegionDX ownership. |
| B7 — Moderation module switch | Turning the module off pauses enforcement without changing stored punishments. Re-enabling resumes unexpired restrictions. Maintenance mode and IP bans use their own module. |
| B8 — Nickname formatting | Raw and expanded text share the RGB, gradient and legacy checks. Gradient policy also covers bare tags, rainbow and transition. |
| B9 — Placeholder thread ownership | Authorization and formatting permissions are captured on the actor's owner. The expansion and save admission run on the selected player's owner. |
| B10 — Global PlaceholderAPI switch | Nickname expansion also requires `integrations.yml → placeholderapi.enabled`. This file requires a restart. |
| B11 — Regional shutdown | Disable stops new writes and waits up to ten seconds. If the queue is still draining, accepted work keeps its pool until it finishes; deferred cleanup then closes the pool and deregisters plugin-owned JDBC drivers. |

## Verification and limits

**1,493 automated tests** passed across 158 suites, including 34 new regression cases and real PostgreSQL, with no failures or skips. The exact standalone JAR passed 144 native checks across Folia, Paper, Purpur and Spigot 1.21.11 with LuckPerms, plus 14 Folia checks with real PlaceholderAPI 2.12.3. The exact regional JAR passed 51 two-worker Folia/Velocity checks and 8 stopped-data checks.

The first unpublished candidate reached the native Folia book test and failed:
applying writable metadata directly to a signed item type was rejected. The
next candidate signed correctly but discarded the converted draft on unsign.
The final candidate uses Bukkit's item factory and commits the converted
metadata directly in both directions. Both preliminary receipts are retained.

Native testing also showed that Folia 1.21.11 can execute a privileged vanilla
`/minecraft:tp` without publishing a cancellable Bukkit teleport event. This
beta closes the EssentialsDX `/spawn` bypass with a check in its travel
coordinator, so it does not depend on that event. A privileged vanilla or
third-party teleport that omits the event is outside this enforcement boundary.

Native checks use Minecraft protocol clients and disposable servers, not a
rendered Minecraft client. The nickname checks use the
[published PlaceholderAPI 2.12.3 server artifact](https://github.com/PlaceholderAPI/PlaceholderAPI/releases/tag/2.12.3)
and independently confirm that the actor and target have distinct Folia owners.
The delayed-write shutdown case uses a deliberately blocked queue in the source
suite; the normal shutdown and durable database state are checked on the real
regional workers. This release does not close the earlier unexplained
Paper regional home-confirmation timeout or add cross-backend TPA. See the
[release checklist](RELEASE_GATES.md) for other previously documented limits.

The packaging checks confirmed 306 renamed internal classes, with no test classes, mapping or sources in either release JAR. The published files match the native-tested hashes and the previous 0.4.2 artifacts were preserved.
