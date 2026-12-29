# Protected EssentialsDX builds

The Standalone, Regional and Velocity Vanish release builds rename internal Java classes and members with ProGuard. A second pass obscures eligible bytecode string constants. Public APIs, Bukkit and Velocity entry points, persisted enum names, and dependency service descriptors retain the names needed at runtime.

String protection applies to plugin-owned string load instructions between 8 and 2,048 Java characters. The JVM resolves and interns each transformed string when that site is first used. Plugin descriptors, configuration files, annotation values, constant fields, and string concatenation recipes retain their usual format. The decoder ships with each jar, so access to the bytecode still allows recovery of names, strings, and logic. Keep credentials out of code and bundled resources.

## Build and verify

Use a Java 21 JDK with the usual EssentialsDX build dependencies.

```powershell
./gradlew.bat verifyObfuscatedJar verifyRegionalJar :vanish-proxy:verifyProtectedJar
```

The server and proxy builds resolve PacketEvents from Maven. To use local PacketEvents jars, pass `-PedxPacketEventsSpigotJar=<path>` for the server builds and `-PedxPacketEventsJar=<path>` for the Velocity build. PacketEvents and MultiRegionDX are installed separately where their features are used.

| Runtime artifact | Gradle output |
|---|---|
| Standalone | `build/private-release/EssentialsDX-<version>-obfuscated.jar` |
| Regional worker | `build/private-release/EssentialsDX-<version>-regional.jar` |
| Velocity Vanish | `vanish-proxy/build/private-release/EssentialsDX-Vanish-Proxy-<version>.jar` |

Gradle applies ProGuard and ASM to the unshaded, plugin-owned classes before adding the runtime libraries. The normal `shadowJar` tasks produce development builds. ProGuard mappings are in each project's `build/private/obfuscation` directory. Keep the exact source revision, transformation rules, mapping, and artifact hash together for stack-trace recovery.

## Licence and distribution

EssentialsDX v0.4.31 was published under GPL-3.0-only. The protected builds continue to include `META-INF/LICENSE`, `META-INF/NOTICE`, and `META-INF/THIRD_PARTY_NOTICES.md`. Obfuscation changes the compiled representation. The GPL terms and recipients' existing rights still apply, including the corresponding-source requirements when distributing binaries.

A future proprietary edition requires confirmation of copyright ownership and a review of all included and linked code. See the [GPL text](https://www.gnu.org/licenses/gpl-3.0.html), [FSF guidance on plug-ins](https://www.gnu.org/licenses/gpl-faq.en.html#GPLAndPlugins), and [third-party notices](../THIRD_PARTY_NOTICES.md).

## Verification record

The [September 16 verification](DEVELOPMENT_VERIFICATION_2026-09-16.md) covers the
new package-flattening profile: 192 renamed classes, public-API compilation, and
native Paper/Folia checks of that exact artifact. The record below is historical.

Verified artifact on 2026-09-10:

`1be783837f079a9e5fe738695aae23698bc220bf11827217215b6f03d576e5e7`

- `verifyObfuscatedJar` passed: **170 internal classes renamed**, no duplicate entries, original non-class resources retained byte-for-byte, no Java sources or recovery map packaged.
- An independent Java 21 API consumer (`tools/verification/ApiCompatibilityProbe.java`) compiled against both the ordinary and transformed JARs, including the service API, stored locations, TPA records and region-provider extension.
- Paper 1.21.11 and Folia 1.21.11: eight-check native kit flow passed (inventory/armor/offhand capture, cooldown editing, confirmation, auto-equip, custom metadata round trip, full-inventory private overflow, recovery and XP tier upgrade).
- Both servers: balance, six native workstations, home save/teleport/removal and configuration preview/confirmed reload passed. Folia also passed persisted sign interaction and LuckPerms denial/restoration checks.
- Spigot 1.21.11 (`4598-Spigot-56165ca-d74c5d8`) and Purpur 1.21.11 (`2568`) also started and passed balance, all six native workstations and home save/teleport/removal. Packet logs confirm workstation types `12,8,15,21,18,13` on all four platforms. All four test servers shut down cleanly.
- The initial Paper kit run failed because creative inventory packets preceded the server's creative-mode acknowledgement during first join. The harness now waits for that acknowledgement; a fresh-account repeat passed. No production code workaround was needed.
- The initial Purpur smoke run was interrupted by a slime killing the test account. A fresh account passed after switching that disposable world to peaceful. This fixture change is not a plugin fix.
- The ordinary release JAR remains byte-identical: `d9bcbf7d72c08d868807bf48b3906957289a21ea44658013c583fe3c0ee13cc3`.

Native evidence is in `tools/acceptance/kits-25579-1789021286052.jsonl`, `kits-25580-1789020906694.jsonl`, `runtime-smoke-25579-1789021247338.jsonl`, `runtime-smoke-25580-1789021181160.jsonl` and `signs-25580-1789020927338.jsonl`. These are disposable loopback fixtures, not production load tests. The fixtures intentionally retain an unsafe moderation salt warning; production owners must configure their own private salt.

Additional smoke evidence: `tools/acceptance/runtime-smoke-25584-1789021454569.jsonl` (Spigot) and `runtime-smoke-25583-1789021529949.jsonl` (Purpur). Server logs are archived in each `.runtime-tests/<platform>-1.21.11/obfuscation-20260910.log`.

The historical 272-test source-suite result does not by itself validate renamed bytecode. These checks are not exhaustive feature, performance, all-version or all-integration certification; Discord delivery, every external economy provider and sustained cross-region multiplayer load were not exercised by this obfuscation pass.

Primary references: [ProGuard limitations](https://www.guardsquare.com/manual/faq), [options and keep rules](https://www.guardsquare.com/manual/configuration/usage), [GPL and plugin relationships](https://www.gnu.org/licenses/gpl-faq.en.html#GPLAndPlugins), [Spigot API licence](https://github.com/SpigotMC/Spigot-API/blob/master/LICENCE.txt), [PlaceholderAPI licence](https://github.com/PlaceholderAPI/PlaceholderAPI/blob/master/LICENSE), [VaultUnlockedAPI licence](https://github.com/TheNewEconomy/VaultUnlockedAPI/blob/master/license.txt).
