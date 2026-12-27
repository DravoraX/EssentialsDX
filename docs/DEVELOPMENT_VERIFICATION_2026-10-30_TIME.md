# EssentialsDX 0.3.5 — standalone world time / partial request checkpoint

October 30, 2026. **This adds time commands, not the requested MultiRegionDX
integration. Regional RTP selection, regional spawn selection and TPA region
labels are not implemented in this artifact.** The supplied SDK was reviewed;
regional packaging and coordinated authority/storage work require the owner's
direction before implementation continues. No MultiRegionDX project was modified.

## Implemented

- `/day [world]`, `/night [world]`, `/afternoon [world]`.
- Independent Time module at `modules/time/config.yml`, including its banner,
  explanations, enable/command switches, exact world-name allowlist and presets.
- Defaults: day 1000, afternoon 9000, night 13000. Values must be integers
  0..23999. These change the world's clock, not a private player clock, and do
  not freeze time or alter gamerules. Dimensions without a normal sun may not
  visibly change; backends do not synchronize their clocks through this command.
- Separate base permissions, default OP only. Other-world targeting by players
  additionally requires `essentialsdx.time.worlds`. Console must name a world.
- World mutation on the global/main scheduler, permission rechecks on the actor's
  owner and a bounded one-second authorization window for deferred global work.
  Reload, world replacement and expired authorization reject pending mutation.
  This is not atomic with an external permission change after authorization.
- Updated help, command/permission guides, descriptor, strict configuration
  validation and the explicit production binding contract (120 commands/28 modules).

The scheduler choice follows the [official Folia overview](https://docs.papermc.io/folia/reference/overview/):
world daylight belongs to the global region. Player permission providers are
never called from that global callback. No repeating task or chunk load is added.

## Exact artifact and evidence

- EssentialsDX-0.3.5.jar.
- Metadata `0.3.5-SNAPSHOT`, Java 21; 15,827,614 bytes.
- SHA-256: `dc9c46559e21337894ab4c56ad58c56d07d0f44013911cae4ee96f986a311249`.
- 274 internal classes renamed; notices/resources/public entry points retained;
  no sources or private mapping packaged. Obfuscation is not encryption/DRM.
- All 373 tested source/resource/build/legal inputs match the final build mirror.
- Final suite: **1,389 tests / 135 suites / zero failures, errors or skips**,
  including actual loopback PostgreSQL. All tasks reran; build took 7m 13s.
- Initial focused run: 494 tests, one failure because the exact metadata contract
  still enumerated the old 117 commands. The three intended additions were added
  explicitly; the equality check was retained. Initial XML is preserved.

Native fixtures use the exact obfuscated artifact, fresh plugin/player data,
reused stopped binaries/terrain, loopback binding and actual LuckPerms 5.5.87.
They do not install MultiRegionDX or the SDK. Every native time query uses the
real server clock; comparisons allow bounded normal daylight progression rather
than pretending time stops between commands.

| Minecraft 1.21.11 | Assertions | Server exit |
|---|---:|---:|
| Folia 14 / `529aabc` | 24 passed | 0 |
| Paper 132 / `c5eb079` | 24 passed | 0 |
| Purpur 2568 / `f57bd86` | 24 passed | 0 |
| Spigot 4598 / `56165ca-d74c5d8` | 24 passed | 0 |

The **96 native assertions** cover all three presets, feedback, ordinary-player
denials, explicit LuckPerms day grants without night/other-world grants, console
world selection, reloadable custom ticks, disabled commands/worlds/module and
reenabling. Existing standalone RTP/Homes/Help still open normally. Menu-opening
checks are not rendered-client or every-button acceptance. Unit tests additionally
cover deferred revocation, revision change, stalled authorization, disconnect
before recheck, world movement/replacement, foreign-thread permission access and
malformed configuration without replacing the working snapshot.

Evidence lives under `private/acceptance-20261030-time/`; the exact artifact,
373-input manifest and private mapping are frozen in `private/build-20261030-time/`.
All four disposable servers and PostgreSQL stopped; their five ports are checked
closed. Existing public 0.3.4 artifact/evidence is preserved. This is not a new
full feature/version/load/visual/audio certificate or a production guarantee.

## MultiRegionDX status — not complete

The owner supplied private API 1.2 / beta 5. Its nine SDK file checksums were
verified, and the handoff, runtime limits, transfer protocol and API interfaces
were reviewed. The SDK is compile-only, must never be shaded, and is not itself
an installable plugin. Review does not certify its runtime or an integration.

Safe integration needs more than a selector:

1. Regional loading must require the runtime/API and fail closed, while normal
   servers must still run independently. Separate standalone/regional artifacts
   are one proposed packaging choice; owner approval has been requested.
2. Every regional teleport must use the SDK, including local destinations. A
   transfer-start result is not arrival. Automatic spawn must respect classified
   arrivals; it must not overwrite transfer restoration.
3. Existing per-server homes/profiles/kit/speed/moderation stores and economy
   writes need a reviewed shared/fenced/idempotent design and migration policy.
   Reading an authority value once is not an atomic storage fence.
4. TPA labels need authoritative metadata, and cross-server TPA additionally needs
   durable authenticated request delivery. The SDK supplies no remote-command bus.
   Same-backend-only operation must be explicit until that subsystem exists.

No unguarded regional adapter, fake completed transfer, proxy-command bypass or
automatic player-data merge is shipped to make those items appear complete.
This standalone/time artifact must not be represented as an approved managed-
worker integration. The owner-only detailed review is retained privately.
