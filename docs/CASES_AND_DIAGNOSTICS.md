# Cases and owner diagnostics

These tools help staff investigate and explain problems. Reports are allegations,
not proof of misconduct, and never automatically punish a player.

## Let players submit reports

Keep `modules/moderation/config.yml -> enabled` and `commands.report` enabled, then
keep `modules/moderation/cases.yml -> enabled: true`. Grant
`essentialsdx.command.report` to the player roles allowed to report.
Like the other commands, `/report` is **not granted to ordinary players by default**.

Example: `/report PlayerName Possible reach hacks during a fight at spawn`.
The player must already be known to this server. Self-reports are rejected. Reasons
must contain 8..1000 characters; the Minecraft client's own command-length limit
also applies. Players can submit **three reports per rolling 60 seconds** by
default. Change `report-rate-limit.maximum` or `report-rate-limit.window-seconds`
in `modules/moderation/cases.yml`. The limit is per reporter and survives
reconnects and restarts. Closing a case leaves its reporting slot in use until
the window expires. The older `report-cooldown-seconds` supplies the window
length when the new window key is absent.

The confirmation includes a plain, copyable case UUID. A success means the case and
its first audit event have committed, not merely that they entered a save queue.

## Give staff the right access

| Role capability | Required permission |
|---|---|
| Read cases, list open cases and read audit events | `essentialsdx.command.cases` |
| Teleport to a visible, online reported player | `essentialsdx.command.cases` and `essentialsdx.cases.teleport` |
| Assign, annotate, attach evidence/appeals, close or reopen | The read node **and** `essentialsdx.cases.manage` |
| Run the permission inspector | `essentialsdx.command.essentialsdx` **and** `essentialsdx.admin.permissions` |
| Run doctor diagnostics | `essentialsdx.command.essentialsdx` **and** `essentialsdx.admin.doctor` |

Assign these through your permission manager; do not grant OP merely to enable reports.
Punishment action nodes, role power/duration limits and evidence rules are separate
from case access. See [all permissions](PERMISSIONS.md) and the comments in
`modules/moderation/policy.yml` before granting punishment authority.

## Review a case

`/reports` and `/cases` open the configurable staff inventory desk. Browse
Open, Closed or All records, inspect a case, and click report/evidence/appeal
cards for the complete paged text. The audit screen reaches every retained event,
not just the latest twenty. See the [case GUI guide](CASE_GUI.md).

Editing buttons require the manage permission. Claim a case, or enter a private
note/reference through the 60-second chat prompt, then review and confirm. A
confirmation compares the displayed revision: if another staff member changed
the case, it rejects your stale change instead of overwriting their work.

Explicit chat commands remain available, including to the console. Replace
`CASE_UUID` below with the full ID returned by `/report`:

1. `/cases list` lists ten open cases. Use `/cases list 2` for the next page.
2. `/cases view CASE_UUID` shows the subject UUID, original reason, reporter,
   assigned staff UUID, evidence, appeal reference, creation date and revision.
3. `/cases assign CASE_UUID` assigns it to you. Append another staff member's UUID
   to assign them instead. Assignment records responsibility; it grants no permissions.
4. `/cases evidence CASE_UUID private-evidence-reference` stores a reference or notes.
   Links are never fetched. A correction keeps the previous value in the audit.
5. `/cases note CASE_UUID Reviewed the reported chat context` adds an audit note
   without changing the original report.
6. If action is warranted, use the normal `/punish` flow with its final confirmation,
   including the case UUID in `--evidence`. A case is not an automatic permission grant.
7. `/cases appeal CASE_UUID private-appeal-reference` attaches the appeal reference.
8. `/cases close CASE_UUID Review completed` closes the case with an audit reason.
   `/cases reopen CASE_UUID New evidence received` reopens it with an audit reason.

`/cases audit CASE_UUID` shows the latest 20 events, including actor, action, UTC time
and details. All earlier events remain in SQLite. There is no delete-case command.
Closing a case does **not** revoke its associated punishment; use the relevant
`/unban` or `/unmute` command with an audit reason separately. Case-to-punishment
cross-referencing is manual in this version; the GUI does not grant punishment
authority or automatically link/apply punishments.

## Privacy and Discord

Store private references, not passwords, access tokens or unnecessarily sensitive
personal data. EssentialsDX redacts case/report arguments from its own command-spy
and staff-command logs, but Minecraft, proxies and other plugins can log commands
independently. Secure those logs and the local case database/backups.

Discord notices are off by default. To enable them, configure the Discord module
and its webhook, then opt into `events.cases` and/or `events.punishments` in
`modules/discord/config.yml`. These notices carry only an opaque record ID, action
type and configured server label. Evidence, reasons, names and IP information are
not included. The September 29 outbox development artifact saves
these notices in the same transaction as the audit, with restart recovery and
bounded retries. See [Discord outbox semantics](DISCORD.md): capacity/expiry can
discard notices, and uncertain HTTP success can lead to duplicate delivery. Inspect
the local record to establish the authoritative outcome; Discord is not evidence storage.

## Explain why a command is blocked

Example: `/edx permissions check PlayerName heal others`.

The player must be online. The inspector resolves registered aliases and shows the
base permission, separate `.others` permission where declared, module/command
switches and known Folia restrictions. `self` is the default targeting mode.
It does not perform the requested action. Conditional kit/world/warp/punishment
permissions, cooldowns, target state and other plugins may impose additional checks.

For RTP, try `/edx doctor rtp nether`. Replace `nether` with a configured destination
key from `modules/rtp/worlds.yml`. The output identifies missing worlds, disabled
destinations, unusable radius/border combinations and height-range concerns, with
the exact configuration keys to inspect. Terrain is not loaded or certified by
this metadata check. If needed, enable `modules/rtp/config.yml -> search.log-diagnostics`,
retry once and review the counters; never disable safe-landing checks to force success.

`/edx doctor report` prints an allowlisted counter summary. It omits configurations,
raw logs, credentials and private player information and does not upload anything.
Review any additional logs yourself before sharing them with support.

## If a save is not confirmed

Do not blindly repeat a punishment or sale. A failed acknowledgement does not prove
the transaction failed to commit. Preserve the reference, restrict further actions,
and have the owner inspect storage and the audit before restarting/retrying.
The moderation write queue is bounded; failures pause writes until review/restart.
See [storage and recovery](STORAGE_RECOVERY.md) for backups, migration, sale states
and the boundaries of external Vault providers. Cases/moderation are local SQLite,
not network-synchronized case management.
