# Migration

EssentialsDX can import EssentialsX homes, warps, and the default spawn from the standard `plugins/Essentials` folder.

1. Make an administrator backup of the whole server.
2. Stop the server and remove/disable EssentialsX so both plugins cannot write or claim commands.
3. Install EssentialsDX and start the server.
4. Run `/edx migrate essentialsx` to scan without changing data.
5. Review user/home/warp/spawn/skipped counts.
6. Run `/edx migrate essentialsx confirm`.
7. Inspect `plugins/EssentialsDX/migration-backups/<timestamp>/migration-report.yml` and test destinations.

The importer performs YAML work asynchronously, rejects symbolic-link files, validates UUIDs/names/finite coordinates, prefers EssentialsX's `world-name` over its UUID field, and skips malformed records. It never modifies `plugins/Essentials`. Existing EssentialsDX homes, warps, and spawn win; a repeat import therefore reports zero imports for already-present values. Before an applied import it copies the current EssentialsDX location snapshot when one exists and always writes a report.

Kits, economy, user toggles, mail, jail data, nicknames, message translations, and arbitrary configuration are not migrated. Their schemas and semantics do not map safely to implemented EssentialsDX features. zEssentials data is not imported because its supplied archive lacked a migration contract and its no-derivatives license prohibits adapting source; an independently documented data schema would be needed.

If a stored world no longer exists, the record remains visible but teleport resolution fails safely. Recreate/rename the world or set the destination again in-game.
