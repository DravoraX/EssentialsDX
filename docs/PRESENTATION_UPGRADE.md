# Economy and presentation upgrade — September 2026

This is an incremental implementation of the September 15 audit, not a claim
that all 54 requirements or all production acceptance gates are complete.

## New functionality

- `/pay` and `/eco` accept case-insensitive `k`, `m`, `b`, `t` amounts. `2.5k`
  means 2500, not 2.5 rounded first. Existing limits, confirmation and provider
  accounting still apply. YAML amounts remain ordinary decimal numbers.
- `/baltop` opens a configurable, read-only leaderboard with eight spaced cards,
  ranking numbers, balances, available online skins, previous/next/close controls,
  loading and unavailable states. `/baltop chat` and console retain chat output.
- Built-in YAML and SQL leaderboard work runs off player-region threads. YAML
  ranking selects at most 100 accounts using O(n log k) time/O(k) temporary memory.
  GUI queries have a four-query admission limit; page navigation reuses a snapshot.
- Announcement groups have independent reloadable intervals. Permission checks
  and presentation run on recipient regions. Reload/shutdown invalidates queued
  old content. Lag does not replay missed automatic announcements in a burst.
- `/announcement Weekend Event | Meet at spawn` sends a configured title/subtitle.
  The pipe separates multiword fields. Input is literal; MiniMessage branding is
  controlled by owner templates, not injected through command text.
- `/countdown 20`, `/countdown`, `/countdown cancel` use a separate module. This
  is presentation only: no command execution or restart. Audience, titles and audio
  are configurable. Timers use monotonic elapsed time and discard stale feedback.
- The setup wizard's module screen now has eight spaced cards per page, retaining
  the draft/page on toggles. Additional modules cannot overflow the old 24 slots.
- `NONE` now actually suppresses configured sounds in the shared sound service.

## Owner configuration

| File under `plugins/EssentialsDX` | Purpose |
|---|---|
| `modules/economy/config.yml` | Provider, money limits, `baltop-size` (1..100) |
| `modules/economy/baltop-menu.yml` | GUI enable/disable, size, layout, labels, lore, textures, sound |
| `modules/announcements/config.yml` | Module, manual command and automatic advert switches, default interval |
| `modules/announcements/content.yml` | Independent group intervals, multiline adverts, title/action-bar entries |
| `modules/announcements/broadcast.yml` | Manual title appearance, audience, timings and sound |
| `modules/countdown/config.yml` | Countdown module, duration limits, audience, titles and sound |
| `modules/core/setup.yml` | Setup appearance and module-page navigation labels |

All new YAML files have ASCII headers and inline explanations. Explicit owner
values are preserved; missing bundled defaults are filled at load time. New files
are installed at startup. Restart once after replacing the plugin JAR; subsequent
supported settings use the existing `/edx reload preview` and confirmation flow.

Announcements remain disabled by default. Enable their module and leave
`automatic-enabled: false` to use only `/announcement`. Store/vote example groups
remain disabled until you customize and enable them. Intervals are seconds:
60 = one minute, 300 = five minutes, 1800 = half an hour, 3600 = one hour.

The new command permissions are `essentialsdx.command.announcement` and
`essentialsdx.command.countdown`. Both default to operator-only, and neither grants
access to regular players. Recipient permission filters are independent of send
permission. The complete guides cover 108 command labels and 183 declared nodes.

## Visual design and boundaries

The UI/UX review informed sparse layouts, clearly named navigation, loading/error
feedback, and written states instead of relying on red/green alone. Authored labels
use small caps and the orange/lime/red palette; dynamic names and amounts remain
readable and unchanged. No decorative repeating inventory animations are added.

Offline rankings work without synchronous offline-player scans or skin HTTP calls.
Skins are copied only from an online player's already-textured profile on their
owning region; unavailable skins use a generic head. External Vault providers do
not expose a standard leaderboard API, so those providers can report no ranking
instead of fabricated results. A leaderboard is a snapshot, not a live balance feed.

The stronger ProGuard profile flattens internal packages and adapts plugin-owned
class-name strings, in addition to class/member renaming. Public APIs, entry points,
event hooks, enum persistence names and dependency notices remain preserved.
This is a deterrent, not encryption, undecompilability, a PIN gate, or changed
licensing rights. Do not publish the private mapping with a release.

## Acceptance status

Fresh automated and isolated native test evidence is recorded in the
[September 16 verification report](DEVELOPMENT_VERIFICATION_2026-09-16.md). Packet
checks establish transmitted inventory/title/sound behavior; they are not a rendered
Minecraft-client visual review or a sustained large-network benchmark.

## Still required before a production claim

The full audit remains the requirements baseline. This upgrade does not implement
maintenance/admission control, IP-ban enforcement, `/tpaauto`, persistent dedicated
walk/fly speeds, `/clearhistory`, the evidence conversation/punishment Discord
workflow, or kit command rewards. Other audit items still include RTP admission
limits/timeouts/fractional surfaces, punishment durable acknowledgement and region
ownership, multi-file crash recovery, complete common teleport presentation,
broader platform/version acceptance, and long-running crash/load/integration tests.
