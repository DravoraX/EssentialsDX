# Trades and inventory history

Both modules are included in Standalone and Regional from 0.4.36. They work with EssentialsDX selling and Worth disabled. Install one backend JAR per server. The Velocity vanish plugin does not handle inventories.

## Trading

Run `/trade` to open the player list. Pending invitations appear first. Click a player to send a request, or sneak and right click a player with an empty main hand.

| Command | Action |
| --- | --- |
| `/trade Alex` | Invite Alex. Use `/trade request Alex` for names that match subcommands. |
| `/trade accept [player]` | Open a pending trade. The chat invitation also has Accept and Decline buttons. |
| `/trade deny [player]` | Decline a request. |
| `/trade cancel` | Withdraw your invitation or cancel your open trade. |
| `/trade toggle` | Turn requests off or on for this login. |

Each player sees their own offer on the left and the other player's offer on the right. Click a stack below to offer it in full or right click to add one at a time. Click a selected stack on the left to remove it or right click to remove one. Each side has 16 slots. Shift and right click an offered shulker box to inspect its contents, then use the arrow to return.

Check both offers before pressing **Ready**. Either player can withdraw approval. Editing an offer or inspecting a box clears both approvals. After both players approve, the clock counts down. Closing either window, leaving, taking damage or teleporting cancels the exchange.

Items stay in their native slots until settlement. EssentialsDX checks both sessions, exact source stacks including metadata, and available space after removing outgoing items. A full inventory can still exchange stacks if the outgoing items free enough space. No overflow is dropped. This is an item exchange. Vault balances and XP are outside the trade.

The default range is 32 blocks in one world. Both players must use survival or adventure on the same backend. Folia must own both players on one tick thread. The plugin does not perform remote handoffs or crash-atomic saves of two separate Minecraft player files. Completed exchanges are logged with player UUIDs and amounts.

Configure request lifetime, cooldown, distance, countdown, disabled worlds, blocked materials, invitation text and icons in `modules/trade/config.yml`. The blocklist checks offered stacks, not the contents of containers. Block shulker variants and bundles too if your rules prohibit transferring their contents.

## Staff recovery

| Command | Opens |
| --- | --- |
| `/invrestore Alex` or `/inventoryrestore Alex` | Inventory history with 36 storage slots, equipped armor and offhand |
| `/ecrestore Alex` or `/enderchestrestore Alex` | All 27 ender chest slots |
| `/invrestore Alex save` or `/ecrestore Alex save` | A new manual backup of both containers |

Use an exact name or UUID. History can be viewed while the player is offline. If multiple saved accounts used the same name, use a UUID. Viewing, manual backup and applying changes have separate [permissions](PERMISSIONS.md#trade-and-inventory-history).

1. Open the timeline and verify the player UUID. The newest event appears first. Use the hopper to cycle through event types and right click it to clear the filter.
2. Select a snapshot. Check the time in UTC, worker and world, then inspect the actual item slots. Switch between inventory and ender chest at that same time using the chest icon.
3. To replace one container, have the player online on the current worker with their menus closed, crafting slots clear and cursor empty. Close any other staff views of that player. On Folia, stand near the player on their tick region.
4. Choose **Review restore**. Verify the player, container, number of changed slots and occupied slot counts. Click the green button within 30 seconds. The target container is replaced in full, including empty slots. The other container, XP, health, location and balance stay unchanged.
5. To undo, open the timeline again, select **Before restore** and review the same container. The server log records the staff UUID, target UUID and both snapshot IDs for completed restores.

Each confirmation first saves a durable safety backup. Changes to either container, session, access or configuration while waiting cancel the replacement. A cancelled attempt may leave a safety backup. Restoring an old inventory cannot remove matching items already dropped, sold or transferred to other players. Check death drops and the trade log before approving a restore.

## History storage

Edit `modules/inventoryrestore/config.yml` to set triggers and retention. Defaults save on death, join, logout and own ender chest close, plus a staggered 15-minute timer. Timer and chest-close saves skip unchanged contents. Manual and safety backups always include both containers. Set `periodic-minutes` to 0 to stop periodic saves. The default limit is 60 records per player and a 14-day cleanup window. Count pruning runs on insert and age cleanup runs during writes at most once per hour per backend.

Standalone stores `modules/inventoryrestore/data/history.sqlite`. Regional uses the existing PostgreSQL connection and table `edx_inventory_snapshots`. Set matching retention policies on every worker. Do not copy the Standalone SQLite file between live workers. Back up the database before major server upgrades. No historical items can be recovered from before recording began.

Snapshots use Paper's native item serialization when available, with Bukkit serialization on Spigot. Reading a native snapshot requires a compatible Paper-family server. A snapshot larger than 4 MiB or an encoded stack above 512 KiB is rejected as a whole. The Spigot kit codec also enforces its own metadata limit. Invalid or incomplete snapshots cannot be applied. A bounded background queue handles database traffic and logs failures.

Both modules support the normal configuration review and reload commands. Reload closes active trade and restore menus. The trade command is available to players by default. The restore commands and save/apply permissions default to operators.
