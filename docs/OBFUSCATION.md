# Private obfuscated builds

EssentialsDX has an optional **rename-only** build that makes casual bytecode reading less convenient. It does not make a Java JAR undecompilable, prevent AI tools from analyzing it, authenticate someone through a comment, or prevent a server owner from patching it. Never describe it as encryption or a source-code password lock.

## What changes

- Internal plugin classes, methods and fields receive short replacement names.
- The September 15 hardening profile also flattens renamed internal packages under `com.dravorax.essentialsdx.internal`, hiding feature/package names. Public APIs stay in their documented packages. Plugin-owned class-name string constants are adapted by ProGuard.
- Original source filenames become `EssentialsDX`; local-variable debugging names are removed. Line numbers remain to support private stack-trace recovery.
- Bukkit entry points, event annotations, the public extension API, reflected Vault entry point and persisted enum names remain stable.
- Dependencies are **not obfuscated**. The existing Shadow relocation for Kyori/Hikari, JDBC native files, service-provider descriptors, YAML configuration and licence notices are retained.
- There is no runtime licensing service, network callback, hidden administrator command, kill switch, password or recovery bypass. This adds no repeating tasks or player checks.

Shrinking, optimization, aggressive overloading and access-rewriting remain disabled. Increasing those settings can break reflection, native inventories or integrations; it must be justified by tests, not by claims of stronger security. Package flattening adds no runtime work and is tested with the transformed artifact.

## Build

Use a complete Java 21 JDK, then run:

```powershell
./gradlew.bat verifyObfuscatedJar
```

The build resolves pinned ProGuard 7.10.0 as a **build-only** dependency. It processes the plugin's own unshaded classes against its compile classpath and JDK modules, then shades ordinary runtime libraries afterward. The normal `shadowJar`, source archive and development workflow remain available and unchanged.

Outputs:

The September 30 destination increment verifies 230 renamed classes;
[exact build/native evidence](DEVELOPMENT_VERIFICATION_2026-09-30_DESTINATIONS.md) identifies
its artifact and remaining acceptance limits. Earlier development artifacts are
kept unchanged; a newer source/build does not retroactively validate an older JAR.
The earlier `dist/private-obfuscated/EssentialsDX-0.1.0.jar` is retained unchanged.
Its internal version remains `0.1.0-SNAPSHOT`. The new development artifact uses
the friendly filename `EssentialsDX-0.2.1.jar` and internal `0.2.1-SNAPSHOT` version.
The October 1 `EssentialsDX-0.2.2.jar` checkpoint (internal `0.2.2-SNAPSHOT`)
verifies 233 renamed classes and has a
[separate exact-artifact verification record](DEVELOPMENT_VERIFICATION_2026-09-30_HISTORY.md).
Build-task output names follow the version configured in `build.gradle.kts`.

| Path | Purpose |
|---|---|
| `build/private-release/EssentialsDX-<version>-obfuscated.jar` | Separate runtime JAR for private staging |
| `build/private/obfuscation/mapping.txt` | Private original-to-obfuscated name mapping; never included in the runtime JAR |
| `build/private/obfuscation/plugin-classes.jar` | Intermediate transformed plugin classes; not a server plugin by itself |

`verifyObfuscatedJar` checks that at least 50 classes were actually renamed, required entry points remain, original non-class resources match, there are no duplicate entries, and Java sources/private mapping files were not packaged. This artifact check is not a runtime compatibility test. Test the **transformed** JAR on your server version with your integrations before replacing an existing installation.

Keep a private copy of the exact source revision, build tools/rules, original JAR, obfuscated JAR and mapping for each artifact hash. Rebuilding can change name assignments. ProGuard ReTrace uses the matching mapping to interpret stack traces; a PIN cannot replace a missing mapping or source backup. Keep these backups outside public release folders and back them up using your normal encrypted storage/access controls.

## Licence and distribution boundary

The owner reports that the project has not been distributed. This optional build does **not** change `LICENSE`, `NOTICE` or third-party obligations, and is presently intended for private staging. The repository still declares GPL-3.0-only. An obfuscated copy does not remove GPL source/modification rights when distributed under those terms.

A future proprietary distribution needs an ownership/provenance and dependency review before changing the licence. In particular, Spigot/Bukkit and PlaceholderAPI have GPL licensing considerations, VaultUnlockedAPI declares LGPLv3, and `compileOnly` describes packaging—not a blanket licensing exemption. This is a review flag, not a legal conclusion that every private Minecraft plugin is prohibited. Obtain qualified licensing advice before commercial closed-source distribution.

The existing `dist/` contains original source/Javadoc archives for the earlier build. They have **not** been deleted or secretly relicensed. Do not accidentally share a complete project, private mapping or source archive believing the obfuscated JAR has protected it. Any public source-delivery obligations still apply under the licence chosen lawfully for that distribution.

## Why there is no PIN comment

Java comments usually do not survive compilation. A comment added as a JAR resource is readable by anyone opening that ZIP. Putting an unlock/recovery value beside an instruction to ask for it gives readers the value. Other AI systems do not have a trusted connection to this conversation or an authentication service that verifies ownership. Owner notices may communicate attribution; they cannot force another tool to refuse analysis.

The short codes supplied in chat are not included in production code, resources, a master password or this guide. Do not reuse them for real credentials. If a separately authorized account/download system is built later, it should use its own strong credentials and genuine server-side authorization; it still would not prevent decompilation of downloaded bytecode.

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
