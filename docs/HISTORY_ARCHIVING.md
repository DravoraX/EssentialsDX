# Audited history archiving (0.2.2)

Included in 0.2.2; automated and native Paper/Folia 1.21.11 checks are documented
in the [verification record](DEVELOPMENT_VERIFICATION_2026-09-30_HISTORY.md).
It is not in the earlier packaged 0.2.1 JAR. Broader release gates remain open.

`/clearhistory` archives inactive records from the normal `/history` and `/warnings`
views. It does **not** erase punishment data, revoke restrictions, delete evidence,
clear cases or reset escalation. Active bans, mutes, freezes and jails stay visible.

## Owner workflow

1. Explicitly grant `essentialsdx.command.clearhistory` and
   `essentialsdx.punish.action.archive` to a trusted owner role. Neither OP nor
   the built-in base-command wildcard grants the complete capability.
2. Run `/clearhistory PlayerName Appeal reviewed and resolved`.
3. Read the count and reason. Within 60 seconds, use the exact supplied
   `/clearhistory PlayerName confirm <token>` command. Otherwise nothing changes.
4. Authorized auditors use `/history PlayerName all`, requiring both
   `essentialsdx.command.history` and `essentialsdx.history.archived`. The GUI is
   paginated; archived records include the archiving staff, timestamp, reason and
   operation reference. Console output is limited to the latest ten records.

Example LuckPerms grants (replace `owner` with your reviewed, trusted group):

```text
lp group owner permission set essentialsdx.command.clearhistory true
lp group owner permission set essentialsdx.punish.action.archive true
lp group owner permission set essentialsdx.command.history true
lp group owner permission set essentialsdx.history.archived true
```

These grants do not replace the staff-power checks below. Do not give archive
capabilities to a normal player group or use a broad wildcard as a shortcut.

Self-archiving and equal/higher staff ranks are blocked using
`modules/moderation/policy.yml`. Player staff need LuckPerms for offline target rank
checks. Permission and rank checks run again at confirmation; changed configuration,
changed visible history, expired tokens and replayed confirmations fail closed.
The review captures exact inactive record IDs: a punishment that expires while
the review is open is not silently added to the archive selection.
At most 128 one-minute reviews are retained, with at most 1000 visible records per
review. Reviews contain no player/entity references. Larger histories require
owner storage review; the command never silently truncates a clear operation.

Disable with `modules/moderation/config.yml -> commands.clearhistory: false`.
Review/success text lives in `messages.yml`; audit title/lore in
`modules/moderation/history-menu.yml`. Dynamic names/reasons remain plain text,
not executable MiniMessage markup. The help menu and permission inspector describe
the extra archive permission.
Existing authored menu labels are deliberately preserved on upgrade. If your old
`history-menu.yml` calls an empty view "Clean Record" or says no records exist,
update `empty-name` and `empty-lore` to the new bundled "No Visible Records"
wording. An empty ordinary view is not proof that the audit archive is empty.

## Persistence and recovery

Each archive writes one immutable row per affected punishment into
`edx_history_archive` in the existing local moderation SQLite database. The shared
operation UUID groups rows from a single confirmed action. All rows commit in one
transaction before cache publication or success feedback. The original punishment
and its issue/revocation audit are unchanged. Update/delete triggers protect the
archive from accidental application-level rewrites; they are not protection
against an owner directly replacing or manipulating database files.

Worker admission is bounded and stale queued work expires. A storage failure pauses
moderation writes until review/restart; do not blindly repeat an uncertain commit.
Restart reloads the committed archive. Back up the entire plugin data directory
with the server stopped. Do not remove the archive table to undo a clear action.
Use the full audit view instead. Archive actions do not currently emit Discord
notifications; the local archive is the authoritative audit.

No existing rows are destroyed by the additive schema. Older JARs ignore archive
visibility and will show the original records again: rollback is not an archive
deletion or a reset of punishment accountability.
