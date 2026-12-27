# Third-party notices

EssentialsDX bundles the following libraries in its shaded JAR:

| Library | License | Purpose |
|---|---|---|
| Kyori Adventure Platform and serializers 4.4.1 | MIT | Cross-platform rich text delivery |
| Kyori Adventure, MiniMessage, NBT, Option and Examination 4.21.0/1.x | MIT | Components, safe rich-text templates, serializer support |
| Xerial SQLite JDBC 3.54.1.0 | Apache-2.0 / BSD-2-Clause notices; SQLite is public domain | Optional local transactional economy |
| PostgreSQL JDBC 42.7.14 | BSD-2-Clause | Optional shared SQL economy |
| HikariCP 7.0.2 | Apache-2.0 | Bounded JDBC connection pooling |
| SLF4J API (resolved runtime dependency) | MIT | JDBC/pool logging facade |

Upstream license and notice resources are retained in the distribution. Texts
with the same `META-INF/LICENSE` or `META-INF/LICENSE.txt` path are concatenated
with explicit separators, never silently discarded. Adventure and HikariCP
packages are relocated to avoid server classloader conflicts. JDBC drivers
retain their original namespaces, including SQLite's native-library resources.

Primary license references: [pgJDBC](https://jdbc.postgresql.org/license/),
[SQLite JDBC](https://github.com/xerial/sqlite-jdbc),
[HikariCP](https://github.com/brettwooldridge/HikariCP/blob/dev/LICENSE).

The build uses (but does not bundle) Spigot API, PlaceholderAPI, LuckPerms API, VaultUnlocked API, JUnit, Mockito, Gradle, and the
Shadow plugin under their respective licenses. Dependency coordinates and exact
versions are declared in `build.gradle.kts` and can be audited from the generated
Gradle dependency report.

EssentialsX and zEssentials are research inputs, not bundled dependencies. See
`NOTICE` and `docs/FEATURE_MERGE_REPORT.md` for provenance and the legal merge
decision.
