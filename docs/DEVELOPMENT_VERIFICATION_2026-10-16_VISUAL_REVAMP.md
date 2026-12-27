# EssentialsDX 0.3.0 · visual revamp verification

October 16, 2026. Development checkpoint, not production certification.

## Exact artifact

- Public filename: `EssentialsDX-0.3.0.jar`; plugin metadata: `0.3.0-SNAPSHOT`.
- Size: **15,784,467 bytes**.
- SHA-256: `0707c597fc48ddc29a544d09572dcaa693e5829408d7ab7e600959a3dd55e718`.
- Built with Java 21. Obfuscation verified **262 renamed implementation classes**.
  Public API consumer compilation against the frozen JAR and Spigot API passed.
- The preceding 0.2.16 public artifact remains unchanged.

## Implemented presentation

Lime primary actions, aqua navigation and baby-blue headings replace the old
red/orange brand defaults. Rose and amber retain destructive/caution meanings.
Small caps remain configurable and dynamic values retain their spelling.
Dark teal inventory title text contrasts with the light vanilla frame; bright
colours are used in dark tooltips instead. No resource pack is required.

Updated all 14 menu families, kit editor/settings/save review, six workstation
titles, messages, announcements, signs, countdowns, help/MOTD fallbacks and console
branding defaults. Spacious layouts, meaningful labels, neutral Close controls,
empty-state guidance and written click instructions replace blanket glass fills.
Homes retain paired beds/dyes, expansion and pagination, with cyan saved beds and
a distinct red deletion confirmation. Kits preview first by default, before the
existing claim review; `primary-action: CLAIM` preserves the older shortcut.

Owner setup → Appearance provides an explicit, reviewed visual preset. It does
not silently overwrite existing installations. Tests cover draft-only behaviour,
preserved gameplay/access switches and refusal to recreate owner-removed
categories. Custom menu presentation is replaced only after review/Apply; custom
chat/announcements, worlds, permissions, kit items/rewards/prices and storage stay
owner controlled. See the [style and upgrade guide](VISUAL_STYLE.md).

## Automated and native evidence

**1,288 tests in 124 suites passed: zero failures, errors or skips**, including
the actual PostgreSQL integration test. The final build completed successfully;
the frozen candidate matches **355 source/configuration/build inputs** in the
build mirror, with no extra/missing source files.

Presentation contracts parse more than 500 bundled templates, check semantic
colour contrast on vanilla backgrounds, and cover all menu families. Existing
owner, permission/revision, stale-view, rapid-click and transfer protections remain
tested. Native snapshot checks also found no leaked presentation markup across
**5,068 captured item-name/lore components**; meaningful inventory-title text
uses dark teal. Decorative muted separators do not carry information.

| Final artifact, Minecraft 1.21.11 | Native views | Clean exit | SQLite integrity/FK |
| --- | ---: | --- | --- |
| Paper | 51 | 0 | 6/6 passed |
| Folia | 51 | 0 | 6/6 passed |
| Purpur | 51 | 0 | 6/6 passed |
| Spigot | 51 | 0 | 6/6 passed |

These **204 observer-free views** cover first-join welcome, homes and their
reviews/options, warps, RTP dimension cards, TPA selection/request direction and
denial, kits/preview/claim/editor/settings/save review, selling, rankings, help,
punishment review, empty history/warnings, cases/evidence/audit/edit review,
administration/setup/theme draft review and all six native workstations.
They are selected workflows, not every possible action/state combination.

Each final fixture also verified ordinary-player command denial, one kit delivery,
one three-diamond sale despite rapid confirmation clicks, a durable matching
credit and exactly `$300.00`, zero pending sales, no sold diamonds in saved player
inventory, and retained starter items/equipped boots. All **24 SQLite databases**
passed integrity and foreign-key checks after shutdown. No test observer was
installed in the final four runs. No new decorative repeating task or texture
lookup was introduced.

Fresh plugin/player state was used. Where recorded, previously stopped disposable
terrain/binaries were reused without playerdata/stats/advancements. This does
not constitute new RTP-terrain generation, cross-region load or restart testing.

## Retained failures and limits

The private evidence keeps preliminary failures rather than deleting them:

- Initial compile/test-fixture errors were corrected before the final build.
- Focused checks initially retained old filler/grey-string expectations. These
  were updated where presentation intentionally changed; a real storage-pause
  caution was restored to amber instead of weakening that assertion.
- A preliminary full test JVM exhausted its heap. Test workers now have a bounded
  lifetime of 32 classes, one fork at a time and 512 MiB each. Both the bounded
  preliminary run and final full run passed. This is not a claim about long-term
  production memory stability.
- Native harness corrections accept Minecraft's permission-hidden command
  response, await the actual delayed welcome and finished loading views, separate
  close/chat frames, and read worn boots from 1.21.11's `equipment.feet` NBT.
- Preliminary Purpur TPA and Spigot menu-transition timeouts remain recorded.
  The final Purpur observer-assisted and observer-free runs, and the final Spigot
  rerun, passed. No unsupported production-cause/fix claim is made from a timeout.

**Not performed:** rendered Minecraft-client visual inspection or listening to
sounds. The installed client was located, but the supported desktop-control
runtime was unavailable; no substitute Windows automation was used. These tests
cannot honestly establish a subjective 10/10 appearance rating.

Not newly certified: the whole requested version matrix, every command/failure
scenario, sustained multiplayer/memory/load behaviour, external providers, actual
Pterodactyl restart policy or fresh-generation Spigot RTP. Existing
[release gates](RELEASE_GATES.md) remain separate; this visual work does not reset
completed historical evidence or declare unrelated gates closed.

Private reproducibility records are under
`private/acceptance-20261016-visual-revamp/` and
`private/build-20261016-visual-revamp/`. Test servers and PostgreSQL were stopped;
the temporary observation addon is retained privately, not in the distributable.
