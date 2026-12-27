# Staff report inbox

`/reports` or `/cases` opens the configurable staff inbox. Reports are allegations, not
automatic punishments. The desk never fetches evidence URLs or revokes a punishment
when closing a case. Use `/punish` or the relevant revocation command separately.

## Staff workflow

1. Open `/reports`. Use the filter to switch between Open, Closed and All.
   `/cases gui 1 all` opens the full history directly.
2. Left-click a player head to visit the reported player. This requires visit
   permission and an online, visible subject on the same server. Right-click
   to read details. Without visit permission, either click reads the report.
   Identity, reporter, assignment and dates have their own detail card.
3. Click text cards to read complete text in eight-line pages. Preview cards are
   abbreviated; stored text and full readers are not truncated.
4. Click Claim Case to assign yourself. Add Note, Update Evidence, Update Appeal,
   Close Case and Reopen Case accept text through a 60-second chat prompt.
   Type `cancel` to cancel; quitting or reopening the browser cancels pending input.
5. Read the review, optionally open its complete proposed text, then Confirm & Save.
   No edit occurs merely by opening the review. Cancel returns without saving.
6. Browse Audit Trail for all retained events and their full details. Corrections
   keep previous evidence, staff, UTC date and action in the immutable SQL audit.

Close/reopen reasons need at least eight characters. Other notes/references are
nonempty, up to 1000 characters; evidence accepts up to 2000. Minecraft may impose
a shorter chat/command limit. No control characters are accepted. Use private
reference IDs, not credentials or unnecessarily sensitive personal data. The chat
prompt is cancelled by EssentialsDX, but other plugins/proxies may still log it
or change cancellation; it is not an end-to-end private messaging service.

## Permissions and switches

- Read: `essentialsdx.command.cases`.
- Edit: the read node **and** `essentialsdx.cases.manage`.
- Visit: the read node **and** `essentialsdx.cases.teleport`. Vanish visibility
  and normal teleport safety checks still apply.
- Reports: `essentialsdx.command.report`; reports never grant case-reading access.
- All these nodes default to OP, not ordinary players. Grant exact nodes through
  LuckPerms or your permission manager; do not give OP to enable a feature.

The moderation module, `commands.cases`, `modules/moderation/cases.yml -> enabled`
and `modules/moderation/case-menu.yml -> enabled` must permit the GUI. Disabling
only the GUI preserves `/cases list/view/audit` and explicit chat edits.
`actions.<action>` switches hide/deny that **GUI** edit, not its chat command.
To remove editing authority everywhere, remove `essentialsdx.cases.manage`.
The GUI Claim action assigns the clicking staff UUID; use
`/cases assign <case UUID> <staff UUID>` to assign another staff member.

## Owner customization

Edit `modules/moderation/case-menu.yml`, then use `/edx reload preview` and
`/edx reload confirm`. Invalid configuration retains the working snapshot.
This YAML includes a banner, explanations and all defaults:

- `size`: 36, 45 or 54 slots; slot indices start at zero.
- `content-slots`: case/audit card positions. Up to twenty cards are queried per
  SQL page, with full totals and page controls; default spacing shows nine.
- `player-heads`: show subject heads using cached online skins when available.
  Offline subjects get a generic head. Set it to false to use status materials.
- `visit-enabled`: disable teleporting from the inbox while keeping case details.
- `*-slot`: navigation, detail and review positions. Colliding/out-of-range
  controls relocate safely when the menu shrinks; inspect the result after editing.
  Each opened view holds one layout snapshot, even if SQL completes during a
  reload; the next view uses the new layout. Permission/module checks remain live.
- `*-material`, `*-name`, `*-lore`: optional vanilla icon/text overrides.
- `*-texture`: optional Mojang texture hash, never an arbitrary network URL.
- Titles and authored text use the global appearance palette/small-caps setting.
  Dynamic report, evidence and player values remain escaped literal text.

Green identifies open/confirm actions, red close/cancel actions and orange review
or navigation. Labels explain the action as well as color. The loading view is
explicit; there is no repeating decorative animation or entity scan.

## Durability and concurrency

Reads and changes run on the bounded async moderation worker; player/inventory
and permission operations run on the viewer's owner scheduler. Case state, audit
and eligible Discord notice commit in one SQL transaction before success feedback.
Reviews carry the exact displayed revision. Another staff change or a repeated
confirmation is rejected without an extra audit entry. Shortcut/drag transfers are
cancelled; accepted clicks are single-use and transition after the event finishes.

Closing a view/disconnecting cannot cause a delayed SQL reply to reopen it. A
permission change before action admission denies the edit. Revocation or disconnect
**after admission** can suppress feedback without undoing a committed edit: inspect
the case/audit before retrying an uncertain outcome. This is not a globally atomic
transaction with a permission provider. Cases are local SQLite, not network-shared.

Database backups and notification retry/duplicate limits remain described in
[storage recovery](STORAGE_RECOVERY.md) and [Discord](DISCORD.md). Explicit
`/cases audit <UUID>` still prints only the latest twenty; use the GUI for all pages.
Case-to-punishment references remain manual. Rendered-client visual/audio and
the full requested platform/version/load matrix remain release acceptance work.
