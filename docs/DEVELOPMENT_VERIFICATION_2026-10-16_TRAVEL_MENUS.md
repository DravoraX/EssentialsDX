# 0.2.16 travel-selector acceptance — October 16, 2026

Development checkpoint. Four-platform native verification passed. This checkpoint
advances L1 warps/RTP/TPA menu coverage, not the whole
plugin's feature, platform/version, capacity or rendered-client certification.

## Frozen artifact and automated checks

`EssentialsDX-0.2.16.jar`, metadata `0.2.16-SNAPSHOT`, 15,778,528 bytes.
SHA-256: `8d5f7954a407d26b105f9ed242792ab4443135d7900f0daaebf78c75feb1a2ac`.
Private build/evidence: `private/build-20261016-travel-menus` and
`private/acceptance-20261016-travel-menus`. The 0.2.15 public artifact is preserved.

The focused suite passed **73 tests / 7 XML suites**. The full Java 21 build passed
**1,277 tests / 122 XML suites**, zero failures/errors/skips, including actual
PostgreSQL 18.6 independent-pool concurrency/admission/replay. Full duration was
6m 27s. Obfuscation verification passed with 261 renamed implementation classes;
an independent consumer compiled against only the frozen obfuscated JAR and
Spigot API. Local PostgreSQL was then stopped. No command, permission, schema or
public API migration is required; the original three-argument selector overload
is retained.
All 352 canonical source/resource/build/wrapper/notice inputs match the mirror.
The frozen/public JAR retains 60 bannered YAMLs and three notices, with no duplicate
ZIP entries or private source, helper, mapping, database or JFR content.

## Fixed and covered

- Each shared travel view belongs to its opener and configuration revision.
  A foreign viewer cannot schedule an action on the opener's captured callback.
- Only ordinary left/right clicks select cards. Shift, hotbar, offhand, drop and
  double-click gestures cannot confirm; inventory transfers/drags stay cancelled.
- One owner task is admitted per view, even for a burst of 100 unit-test clicks.
  No global session cache, per-player timer or background cleanup loop was added.
- Close/replaced views, disconnect/retirement, access revocation, disabled features
  and stale settings prevent the queued action. Access/revision is checked after
  closing too, since other plugins can run close handlers.
- Warp cards retain immutable destination entries, not a caller's mutable
  `Map.Entry`. Removed/replaced locations are refused; the live warm-up guard
  rechecks destination, permission, module/command, online state and revision.
- `/tpahere` now passes its actual direction to the selector and uses configurable
  `player-here-lore` on every page. Missing-key fallback and an intentional `[]`
  are supported. `/tpa` keeps `player-lore`; shared base permission remains
  `essentialsdx.command.tpa`. A stale expired-request snapshot displays zero, not
  one second. Acceptance/denial still rechecks exact identity and expiry.

[TravelMenuControllerTest](../src/test/java/com/dravorax/essentialsdx/menu/TravelMenuControllerTest.java)
adds 23 rendering/selection/gate cases, using the real controller with mocked
native items. [TpaSelectorCommandsTest](../src/test/java/com/dravorax/essentialsdx/command/TpaSelectorCommandsTest.java)
adds four command-to-menu/service tests. Existing RTP/service exact-request,
expiry and concurrency tests remain part of the passing suites. These are not
Minecraft-client visual or audible-sound reviews.

## Failure evidence retained

Before the production patch, 19 selector tests reproduced nine failures on the
old implementation. The foreign-owner test was then strengthened to assert that
no task is scheduled on any player; it separately failed on the unchanged old
implementation. Failure XMLs/logs are retained alongside the passing results.

The first Folia native attempt passed shortcuts/authorized warp warm-up/cancel,
revoked warp/reviewed reload and revoked RTP-card checks. Its test assertion then
looked for plain ASCII in authored small-caps lore. Cleanup removed the temporary
warp/grants, stopped the server and removed the helper. The harness now records
and normalizes serialized item text before the same direction assertion. No
production bytecode, JAR hash or server protection was changed for that retry;
the failed attempt remains recorded.

The first independent post-check assumed explicit homes/warps YAML headers.
Both original and final files validly omitted those empty groups. The checker
now compares matching absence as absence; it did not drop the comparison or
fabricate data. The corrected checks passed without a production/JAR change.

## Native scope and results

Sequential Folia/Paper/Spigot/Purpur 1.21.11 checks use the same frozen JAR and
fixed private loopback fixtures. A separate, never-bundled helper temporarily
grants only warp/RTP/TPA base nodes to the existing non-OP test account on its
owner thread. Existing staff OP status is not changed. Stopped plugin/native
player/previous-JAR backups are retained; no automatic independent data rollback.

The fixed workflow checks actual menu packets, transfer-gesture rejection, warp
warm-up/cancel, access revocation, reviewed reload invalidation, RTP cards with
revoked selection, `/tpahere` lore and right-click denial, and `/tpa` left-click
reviewed acceptance with rapid clicks. Five-second warm-ups are cancelled before
movement. The temporary warp and grants are removed, then economy/home/six
workstations, diagnostics and clean shutdown are exercised.

| Exact 1.21.11 fixture, Java 21 | Five named menu groups | Economy/home/six workstations | Clean Java exit |
|---|---|---|---|
| Folia build 14 | PASS (after retained harness retry) | PASS | 0 |
| Paper build 132 | PASS | PASS | 0 |
| Spigot 4598-Spigot-56165ca-d74c5d8 | PASS | PASS | 0 |
| Purpur build 2568 | PASS | PASS | 0 |

Independent post-stop checks passed on all four: exact installed hash, no test
helper/remapped helper, non-OP actor, original inventory, dimension/position (under
0.15-block tolerance for ordinary physics), original homes/warps, absent temporary
warp and acknowledged grant removal followed by command denials. Natural health
regeneration, timestamps and native player files are not claimed byte-identical.
Both economy fixture balances remain 1,000, the seller inventory is empty and
there are no pending sales. Completed-sale totals are 30/27/6/12 for Folia/Paper/
Spigot/Purpur, with every completed row matching its recorded successful credit;
ledger history was not restored backwards. All **24/24 SQLite integrity and
foreign-key checks** passed with no temporary failure trigger. All four Minecraft
listeners and local PostgreSQL were verified stopped.

Warnings are retained, not suppressed: offline loopback fixtures and upstream
notices, Paper's existing YAML-to-SQLite notice and disposable Spigot/Purpur
moderation salt warnings. Set a private production salt and review doctor output;
passing fixture behavior is not approval to deploy insecure fixture settings.

This is not a new native RTP terrain/safe-location run or teleport-completion
matrix. It does not reset earlier passing crash/recovery evidence, close every
GUI workflow, remove guarded Spigot pregeneration requirements or certify the
complete requested version range. See [release checklist](RELEASE_GATES.md).
