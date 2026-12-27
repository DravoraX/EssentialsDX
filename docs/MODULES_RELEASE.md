# Kits, Signs and Discord — release verification

9 September 2026 · EssentialsDX 0.1.0-SNAPSHOT · development release

## Delivered scope

The plugin now declares 105 canonical command labels, 179 permission nodes, 24 independently gated modules and 51 packaged YAML resources. Each YAML has an EssentialsDX banner. New content lives under `modules/kits/`, `modules/signs/` and `modules/discord/`; shared core files remain in their established locations.

- **Kits:** permission-filtered collection, exact item preview, copy-only in-game studio, inventory/armor/offhand capture, reviewed price/cooldown editing, five-tier progression, money OR XP upgrades, permission-based enchantment/durability bonuses, empty-slot auto-equip and persistent private overflow.
- **Signs:** optional protected action buttons for kits, warps, spawn, workbench and balance. These call plugin-owned commands as the clicking player, never arbitrary console text.
- **Discord:** optional outbound public-chat/join/quit webhooks. Bounded background delivery, restricted HTTPS destinations, mention suppression, privacy guards and safe diagnostics. No real webhook is contacted by automated tests.

The native inventory design uses spacious six-row kit screens, a separated eight-card browser, exact 41-slot item previews, clear review/cancel actions and the red/orange/lime/green palette. The UI/UX skill informed spacing, action hierarchy and text labels alongside status colors. Small caps apply to authored labels, not player names, commands or item metadata. Minecraft owns chest textures and slot geometry; this is not a custom resource pack.

## Automated verification

**272 tests passed in 57 suites; zero failures, errors or skipped tests.** The final integrated run completed on September 9 with Java 21, including the real PostgreSQL test. Gradle completed `test shadowJar sourcesJar javadocJar`; source-matched JAR, sources and Javadoc artifacts are in `dist/`. An interrupted packaging/test run was not counted as a pass; the suite was rerun to completion. Reports are preserved under `.runtime-tests/module-release-20260909/`.

New-feature coverage includes 58 kit catalog/item/service/ledger/menu tests, 18 Signs tests, 22 Discord tests and two command-level diagnostics tests, alongside the existing regression suite.

The suite includes real SQLite and optional real PostgreSQL economy tests, kit ledger rollback/reopen/capacity checks, GUI transfer cancellation and rapid-click tests, stale configuration and permission checks, ownership/cancellation tests, protected-sign checks and mocked Discord queue/transport tests. Test counts alone are not a security or concurrency certification.

## Native runtime evidence

| Platform | Java | New-module build checks |
|---|---:|---|
| Paper 1.21.11 build 132 | 21.0.12.1 | Complete kit protocol acceptance and clean shutdown |
| Folia 1.21.11 build 14, two region workers | 21.0.12.1 | Complete kit protocol acceptance, doctor/debug, clean shutdown |
| Spigot 1.21.11 build 4598 | 21.0.12.1 | Startup, doctor/debug, clean shutdown |
| Purpur 1.21.11 build 2568 | 21.0.12.1 | Startup, doctor/debug, clean shutdown |
| Paper 26.2 build 121 | 25.0.4.1 | Startup, doctor/debug, clean shutdown only |
| Folia 26.1.2 build 8 | 25.0.4.1 | Startup, doctor/debug, clean region shutdown only |

The tested runtime JAR had SHA-256 `8289f3cadf7fdffeb76aebde059d26ea7d36d16f5a34b130b66d7796fb2dfa66`. The final packaging pass additionally corrects diagnostic storage labels and a YAML documentation path; the feature implementation used by these native checks is unchanged. Final distributable hashes are in `../dist/CHECKSUMS.sha256`.

The final JAR, SHA-256 `d9bcbf7d72c08d868807bf48b3906957289a21ea44658013c583fe3c0ee13cc3`, also passed Folia 1.21.11 startup/doctor/debug/shutdown and native Signs creation/use checks. An actual native sign became formatted and waxed, invoked balance as the clicking player, refused an explicitly revoked LuckPerms sign-type permission, and worked after permission restoration. Evidence: `tools/acceptance/signs-25580-1788980336871.jsonl` and `.runtime-tests/folia-1.21.11/logs/modules-signs-20260909.log`. This does not cover all sign types or protection-plugin combinations.

After a clean server stop/start, the same sign still invoked balance and respected deny/restore without being recreated. Restart evidence: `tools/acceptance/signs-25580-1788980623189.jsonl` and `.runtime-tests/folia-1.21.11/logs/modules-signs-restart-20260909.log`. The temporary permission override was removed after each test. The fixture sign/support remain in the disposable test world.

Paper and Folia kit checks covered eight assertions: inventory/armor/offhand capture, cooldown editing, claim confirmation, auto-equip, exact metadata round-trip, full-inventory overflow, later overflow recovery, and XP tier-upgrade preview. The sword fixture retained custom name, custom-model floats, Sharpness III and a custom data tag across capture and delivery. This is one custom-item fixture, not proof of every third-party item format.

Native evidence is retained locally:

- `tools/acceptance/kits-25579-1788961701181.jsonl` — Paper pass.
- `tools/acceptance/kits-25580-1788962251745.jsonl` — Folia pass.
- `.runtime-tests/{paper-1.21.11,folia-1.21.11}/logs/modules-kits-20260909.log`.
- `.runtime-tests/{spigot-1.21.11,purpur-1.21.11,paper-26.2,folia-26.1.2}/logs/modules-smoke-20260909.log`.

All fixtures were loopback-only. Doctor correctly warned about their unchanged example moderation hash salt; production owners must set a private salt. Paper 26.2 also emitted native Windows OSHI/Perflib/SystemReport warnings before plugin enable, with no EssentialsDX frames. No plugin exceptions or linkage errors appeared in the successful native runs.

### Defect found by native testing

Paper 1.21.11 exposes 43 inventory entries, including BODY/SADDLE, while a conventional player kit uses 41. A bulk inventory snapshot caused a delivery to be quarantined for review. Delivery now snapshots and applies only slots 0–40 and leaves extra platform slots untouched. A regression test verifies that neither bulk replacement nor access to the extra slots occurs. The successful tests above ran after this fix. The earlier held fixture record was preserved, not blindly replayed.

The first Folia harness attempt also used the unavailable vanilla `/minecraft:item` command. The harness now uses normal creative inventory packets to prepare the operator's test inventory; no plugin ownership checks were weakened.

## Reproduction

Build with Java 21:

```powershell
./gradlew.bat test shadowJar sourcesJar javadocJar --rerun-tasks --no-build-cache
```

The real PostgreSQL test requires `EDX_TEST_POSTGRES_URL` pointing to an isolated test database with its documented credentials; without it that test is skipped. See [storage tests](STORAGE_RECOVERY.md). On this Windows/OneDrive workspace the build is run from a local source mirror to avoid filesystem snapshot failures; authoritative sources remain in the project.

For the kit harness, use a disposable 1.21.11 fixture on one of the explicitly allowed loopback ports, install the development JAR and existing `.runtime-tests/client` dependencies, and grant OP to a dedicated offline test account. That account must start at tier 1 of the bundled `starter` kit. Run:

```powershell
node tools/acceptance/kits.cjs 25580 DXAudit
```

The harness **clears/replaces that account's inventory**, creates/overwrites `dx_acceptance`, `dx_received` and `dx_overflow_received` fixture kits, and upgrades its starter tier. Never run it against production. For repeat runs, use a fresh authorized test account at starter tier 1; do not reset a production ledger. It records a PASS only after the assertions finish. Protocol assertions are not a rendered-client screenshot or listening test.

`tools/acceptance/signs.cjs` is also fixture-only. It needs the enabled Signs module, LuckPerms, OP test account `DXAudit`, and solid terrain immediately below the account. It places a nearby support/sign, changes only that test account's sign-type grant temporarily and restores it. Passing a JSON `{x,y,z}` as its third argument checks the already-created sign after restart instead of creating another one. Use the coordinates emitted by the creation run, not arbitrary production locations.

## Upgrade checklist

1. Cleanly stop and back up the server, native player data and existing plugin directory. Replace the old EssentialsDX JAR; do not leave two copies in `plugins/`.
2. Start once to generate the new module folders. Signs and Discord remain opt-in. Configure kit definitions and grant individual command/action/per-kit nodes; non-operators receive no commands automatically.
3. Existing custom help categories are preserved. Merge `categories.kits` from the bundled help file into a free slot, then use reviewed reload. See [configuration upgrades](CONFIGURATION.md#upgrade-and-reload-behavior).
4. Review [all commands](COMMANDS.md), [all permissions](PERMISSIONS.md), [kit setup/recovery](KITS.md), [sign policy](SIGNS.md) and [Discord privacy](DISCORD.md).
5. Test your actual Vault provider, custom items, protection plugins and staff grants on a staging copy before rollout.

## Remaining release gates

- No claim of universal version support: standalone CraftBukkit, final 26.3 and a full 26.x feature matrix remain unverified. See [version support](VERSION_SUPPORT.md) and the existing [Folia restrictions](FOLIA.md).
- Kits use local SQLite, not a shared network kit backend. Native player saves, XP/Vault charges and SQLite are not one atomic transaction. Ambiguous outcomes are held for manual review; there is no automatic refund/replay command. See [recovery boundaries](KITS.md#durable-overflow-and-crash-recovery).
- Kit saves use native player-data checkpoints on the owning thread. Kit SQL latency/queue counters are not yet instrumented, and completed audit history requires operator retention planning. No large-network capacity claim is made.
- Discord is outbound-only, best-effort and nonpersistent. No inbound bridge, account linking, role synchronization or standalone points integration is included. Real-channel delivery needs owner-authorized verification.
- Native Signs creation/use was checked on Folia 1.21.11 only. Other platforms, all sign types, protection-plugin combinations, supporting-block protection and persistence across server upgrades still require staging checks.
- New kits have not undergone a sustained multi-player, multi-region soak or heap-retention profile. Historical command soaks do not certify the new feature. Rendered GUI/sound review and broader item/permission fault scenarios remain necessary.

This is a tested development increment, not a promise of zero defects, zero leaks or production readiness on every server.
