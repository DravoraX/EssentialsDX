# Kits: collection, studio and recovery

## Shared kits on Regional workers

Regional supports the same player menus, exact previews, private overflow
and shared claim cooldowns. Enable `features.shared-kits` only after upgrading
the workers together. Give players `essentialsdx.command.kit`, the permission
configured on each kit, and `essentialsdx.kits.claim` to collect overflow. A
player who should buy a new tier also needs `essentialsdx.kits.upgrade`.

Define Regional loadouts in `modules/kits/definitions.yml` and copy the same
configuration to each worker. Use `claim-money` for the claim price. For each
upgrade tier, set either `upgrade-money` or `upgrade-levels` and leave the other
at zero. To offer XP upgrades, upgrade every worker to 0.4.25 or later and enable
`features.shared-kit-xp` on each. The editor and command rewards below apply to
Standalone. Review the deployment and backup instructions before sharing a
catalog. [Regional kit setup](MULTIREGION.md#shared-kits-and-nearby-spectate-0424)

## Edit kit settings

Open /kit edit <name>, then choose **Settings**. Edit the precise claim price,
cooldown in seconds, maximum claims per player, access permission, and display
name. Change the icon by entering a Minecraft item name or choosing **Use held
item**. The enable switch applies to the entire kit. The optional progression
controls edit upgrade coins or XP levels. Use **Review Save** to apply the draft,
or return to the item canvas to edit its contents.

A claim limit of 0 means unlimited. Positive limits count confirmed grants per
player and kit from the release that introduced claim tracking. Cancelled grants
do not consume the limit. Counts survive restarts and journal pruning.


Kits is an independent EssentialsDX module. It does not import or copy EssentialsX kit definitions. Use `modules/kits/config.yml` to disable it, and `definitions.yml`, `menu.yml`, `editor.yml`, and `messages.yml` for separate content, player menus, editor controls and feedback. The remaining top-level YAML files are shared core settings, not loose kit configuration.

0.2.9 adds a separate `modules/kits/rewards.yml`, OFF by default, for trusted
owner-allowlisted PLAYER/CONSOLE command additions. Recipients need the separate
`essentialsdx.kits.command-rewards.receive` permission. Reservations and review
prevent automatic replay of an uncertain command; arbitrary downstream effects
are not exactly-once or automatically Folia-safe. Read the
[trust, recovery and scheduler limits](RELIABILITY_0_2_9.md#trusted-kit-command-rewards)
before enabling it. The GUI editor cannot create console command templates.

In 0.3.1, pending rewards resolve `%player%` from the same account's current name
on its owning thread at dispatch. UUID/tier remain bound to the grant. Previously
stored, already-rendered command strings cannot safely be rebound automatically;
inspect old pending rewards around account renames before compensating anything.

## First setup

1. Give yourself the base `essentialsdx.command.kit` and administrative `essentialsdx.kits.edit` permissions. Operators have these by default. Never give edit to ordinary players: it can intentionally copy arbitrary item stacks and change costs.
2. Arrange a loadout in your inventory, armor and offhand. Run `/kit create warrior`. Review the captured stack count, permission and confirmation. Existing names are refused. Use `/kit save warrior` only to review replacing an existing loadout. Your original items are not consumed.
3. Run `/kit edit warrior`. Click an item in your lower inventory to select a copy brush, then click canvas slots. Shift-click copies to the first free inventory slot. Right-click a canvas slot to erase. Dragging copies the proposed item amounts; it never transfers the real cursor stack.
4. Open **Settings** to change claim price and cooldown. Left-click increases, right-click decreases. Step sizes are in `editor.yml`. Save requires another confirmation; closing without saving discards only the draft.
5. Grant players `essentialsdx.command.kit`, `essentialsdx.kits.claim`, and `essentialsdx.kits.warrior`. They can now browse, review a purchase, and collect overflow. All three serve different purposes; access to the command alone never unlocks a kit.

```text
/lp group default permission set essentialsdx.command.kit true
/lp group default permission set essentialsdx.kits.claim true
/lp group default permission set essentialsdx.kits.starter true
```

Canvas slots 0–35 map to the inventory, 36 boots, 37 leggings, 38 chestplate, 39 helmet, and 40 offhand. Additional platform equipment slots, such as BODY/SADDLE, are left untouched rather than included in this loadout. The editor is a **copy canvas**, not a real deposit container: native inventory transfers are cancelled, so preview/editor icons cannot be taken. Equipment already worn is never replaced during delivery. Automatic equipment behavior can be disabled in `overflow.auto-equip`.

## Player commands

| Command | Behavior |
|---|---|
| `/kits` | Paginated, permission-filtered collection |
| `/kit <name>` | Review a claim and its price before confirmation |
| `/kit preview <name>` | Exact read-only items, including metadata and eligible rank boosts |
| `/kit claim` | Deliver up to 41 queued stacks that fit; leftovers remain private |
| `/kit upgrade <name>` | Review and buy the next tier for future claims |
| `/kit save <name>` | Review a copy of your whole current loadout as tier 1 |
| `/kit create <name>` | Review a new loadout; never overwrite an existing kit |
| `/kit edit <name> [tier]` | Build or edit a tier with in-game settings |
| `/kit review <player-uuid>` | Staff-only readout of uncertain transaction references |

The menu automatically centers small collections and shows up to eight spaced cards per page. In 0.3.0, ordinary clicks preview the exact items first; the lime Claim button then opens the existing final price/access review. `primary-action: CLAIM` in `menu.yml` restores left-click claim review/right-click preview; update `card-lore` to match. Locked kits explain that staff control access; viewing a card does not grant claim access. `menu.yml` controls size, card slots, labels, lore, colours, navigation textures and locked-kit visibility. Empty filler and an unused overflow button are hidden by default. Native chest textures, fonts and slot geometry come from Minecraft; a resource pack is needed to replace them. Small caps follow the global appearance setting, while names, prices and commands retain normal spelling. See the [Lime + Aqua visual guide](VISUAL_STYLE.md) for reviewed adoption on existing servers.

## Progression and permissions

Progression controls are now hidden by default in both `menu.yml` and `editor.yml` (`show-progression: false`). Existing tiers, command access and player progress remain intact. Set these switches to true if your server uses tiers; ordinary servers can keep the simpler claim/preview flow.

Run `/kit edit warrior 2` after saving tier 1. Add stronger items and configure the cost to unlock tier 2. Continue sequentially up to tier 5. An upgrade changes future claims only: it neither edits items the player already owns nor resets a cooldown. Players additionally need `essentialsdx.kits.upgrade`.

Each upgrade uses **money OR XP levels**. The editor clears the alternative cost when you select a currency. Money costs must fit the economy's configured decimal precision; a price requiring rounding is rejected. Paid kits are unavailable while the Economy module is disabled. Vault/VaultUnlocked economy providers are supported through the existing economy service, but Vault has no points-price API; standalone points plugins are not integrated here.

`rank-boosts` in `config.yml` maps custom permission nodes to bounded enchantment bonuses and durability repair. Grant those nodes to LuckPerms groups; no rank-name lookup or LuckPerms dependency is needed. Bonuses affect copies and previews, not the saved original. Highest eligible bonuses win rather than accumulating. An example VIP permission is provided with zero bonuses and no default grant.

## Item fidelity and limits

Captured stacks use Bukkit's full item serialization, including item meta, custom model data, enchantments, potion data, persistent data and the platform's serialized unhandled components. Encoded strings avoid manual metadata editing. This is not a guarantee that a different plugin's transient in-memory state, future components, or data from a newer Minecraft version can survive a downgrade. Test custom items on your actual server/plugin combination before rollout. No Java object-stream deserialization is used.

Limits are deliberate: 256 kits, five consecutive tiers each, 41 captured stacks per tier, bounded metadata, 41–2,000 queued stacks per player (216 by default), and 64 concurrent service operations. Player-owned GUI sessions are not stored in a global session cache. There is no repeating kit scan or entity scan. Menu/catalog data is cached by configuration revision; SQL and file writes run away from region threads. Native item conversion, inventory access and player-data checkpoints stay on the player's owning thread.

## Durable overflow and crash recovery

On Standalone, `modules/kits/data/kits.sqlite` stores cooldowns, tiers, queued
items and transaction audit records locally. Keep it on the server's own disk.
Standalone kits use the configured economy backend for payments. Regional
workers store shared kit state in PostgreSQL.

Before charging, the ledger reserves cooldown and capacity and records the intended cost. Before delivery, it marks the exact queued items in flight. The player owner applies the inventory change or XP charge and requests a native save. An asynchronous reader then checks the exact operation receipt in the current player file before committing delivery or the tier upgrade. If the checkpoint cannot be confirmed, the operation remains held for review.

Minecraft player data, a Vault provider and SQLite are **not one atomic transaction**. A crash between their checkpoints is ambiguous. Incomplete payments/deliveries are held for owner review on restart or a detected failure, never automatically granted or refunded a second time. `/kit review <uuid>` shows references, dates, item counts and recorded cost/provider details. Queued items remain claimable even if their original kit permission later changes, but collection still requires the base command and claim permissions: these are already purchased items, not a new grant.

For a held reference: stop the server, back up the complete kits data directory and the relevant player/economy data, inspect `kit_operations` and `kit_items` alongside actual inventory and economy transactions, and resolve the proven outcome. Do not change a REVIEW row to QUEUED by guesswork. There is intentionally no automatic “retry/refund all” command. Administrative SQL repair and any manual compensation require a recorded decision. The ledger exposes an audited discard primitive to code, but it is not a player command. Completed audit records currently need operator retention/backup planning; they are not silently purged.

For backups, cleanly stop the server before copying the complete `modules/kits/data` directory. Never copy only the main database while it is running: WAL contents may hold committed transactions. Keep the matching native player data and external economy backup when testing restoration. Definitions saved through the editor use the existing reviewed configuration backup workflow. Malformed managed YAML, changed revisions or invalid tier structures refuse publication.

## Testing boundaries

0.3.1 binds menus/editor actions to their opener and rejects malformed starter
items or noncanonical tier/slot keys during validation. Write cooldowns and XP
levels as whole YAML numbers, without quotes or decimals; invalid or overflowing
values are rejected rather than silently defaulted or narrowed. See the
[audit-fix verification](DEVELOPMENT_VERIFICATION_2026-10-16_AUDIT_FIXES.md) for the
current artifact's corrected regression tests and native kit checks.

See the dated audit-fix verification above for this build, and `MODULES_RELEASE.md`
for the original module checkpoint. Unit tests are not proof of flawless visuals,
arbitrary third-party custom-item compatibility, or large-network performance.
Use a staging server and test your permissions, economy provider, protected signs
and Discord settings before enabling them publicly.
