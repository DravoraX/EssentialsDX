# Discord outbound bridge

EssentialsDX includes an optional, disabled-by-default webhook module at
`modules/discord/config.yml`. It sends selected public chat, join and quit
notifications from Minecraft to a Discord text channel, plus opt-in durable case
and punishment notices. It is not a Discord bot:
there is no inbound chat, remote command execution, account linking or role sync.
DiscordSRV is not required; avoid enabling two bridges for the same events.

## Owner setup

1. Create a webhook in your Discord text channel's **Integrations → Webhooks**.
2. Put its full private URL in `webhook-url`. Use only the `discord.com` HTTPS
   endpoint shown in the configuration; forum/thread query URLs are unsupported.
3. Set `enabled: true` and choose events individually. All are disabled initially.
4. For public chat, explicitly grant `essentialsdx.discord.relay` to the intended
   players or reviewed LuckPerms group. It defaults to false, including for OP.
   This is an administrator-controlled permission, not a player consent command.
5. Tell your players which events are copied to Discord and configure retention
   and access in Discord. Review the change with EssentialsDX's configuration
   preview/reload workflow, then perform an authorized test in your own channel.

`/msg`, `/reply`, staff chat and cancelled chat are not observed. Vanished/silent
players and null join/quit messages are suppressed. Another chat plugin can use
the legacy public chat event for private or local channels; leave `events.chat`
off unless you have verified that plugin's routing. The bridge is not an audit
log and must not be used as the only record of moderation evidence.

## Formatting

Formats use Discord Markdown and the tokens `{server}`, `{player}`, `{message}`;
they do not use MiniMessage or PlaceholderAPI. Multi-line YAML is supported:

```yaml
formats:
  join: |-
    🟢 **ᴡᴇʟᴄᴏᴍᴇ**
    **{player}** joined **{server}**.
```

Player-controlled Markdown is escaped, mentions are disabled in every request,
and link embeds are suppressed. Messages are bounded to Discord's content limit.
The webhook retains the name/avatar configured in Discord, rather than allowing
players to impersonate different webhook senders.

## Security, lifecycle and capacity

The webhook URL is a secret. Do not commit it or publish support logs containing
the configuration; automatic configuration backups also contain it. Restrict
access to both files and backups, and rotate a compromised webhook in Discord.
Only a validated Discord HTTPS webhook endpoint can be used. HTTP redirects are
disabled, response bodies are discarded, and errors never log URLs or payloads.

For public chat/presence, one bounded delivery worker is allocated when the enabled module handles an
event. HTTP requests never run on a game/region thread. Async chat first schedules
a bounded, coalesced snapshot on the sender's entity scheduler; the delivery queue
contains immutable text, not Player objects. No player scans or repeating Bukkit
tasks are added. A reload makes the old queue ineligible to start another send.
The queue is closed and replaced lazily on the next observed event; if no further
events arrive, its idle worker is retained until shutdown. Shutdown closes HTTP
resources. An already in-flight request cannot be recalled.

The public chat/presence queue is best effort and memory-only. Full queues discard new events; expired
events are discarded. Explicit HTTP 429 responses honor Discord backoff headers,
with bounded retries; exhausted rate-limit buckets also delay subsequent sends.
Timeouts and ambiguous failures are not retried, preventing automatic duplicates.
HTTP 401/403/404 disables that queue until a configuration reload after the owner
fixes the webhook. Local diagnostics count delivery, discard and rate-limit events
without retaining message text. View those counters with `/edx debug` (requires
`essentialsdx.admin.performance` and the base EssentialsDX command permission).
The counters describe the last initialized bridge, not a new delivery attempt;
reading diagnostics does not start a worker or send a request.
Independent server processes cannot coordinate a
shared webhook's limits; use separate webhooks for busy network servers. The public
and moderation workers independently honor response headers; they are not one
shared rate-limit coordinator and may still receive HTTP 429 responses.

## Durable moderation outbox (September 29 development build)

See [exact artifact and verification](DEVELOPMENT_VERIFICATION_2026-09-28_OUTBOX.md).

`events.cases` and `events.punishments` remain false by default. When enabled at
commit time, a notice is inserted into the **same SQLite transaction** as the case
revision or punishment/revocation and its append-only audit. A crash cannot commit
that action but lose an already-admitted notice merely between callback calls.
Legacy imports and actions made while disabled do not generate historical notices.
This is part of local moderation storage, not PostgreSQL or shared-network delivery.

Only opaque record and notice UUIDs, action/type and the configured server label
are sent. Reasons, evidence, appeal links, player/staff/reporter names and IPs are
not copied. Pending records store a SHA-256 route digest rather than the webhook
credential. Protect the moderation database and backups nonetheless. Notice text
uses the existing mention/link-preview suppression.

The independent worker does HTTP off region threads and delegates SQL to the
serialized moderation worker. It resumes pending work after startup without
waiting for a new player event. It polls idle enabled queues every five seconds,
disabled queues every thirty seconds, and observes configuration changes within
about one second. It uses no entity scanning or Bukkit repeating tasks. Shutdown
interrupts the worker/HTTP and leaves unconfirmed records reserved for recovery.

Owner settings under `moderation-outbox`:

- `capacity`: 1–10000 pending notices, default 1000, across all routes. A full queue
  **discards the new notice and increments a durable counter**, but does not block
  moderation. An actual SQL failure rolls the action/audit/notice transaction back
  together and follows the existing uncertain-commit fail-closed workflow.
- `retention-seconds`: 60–604800, default 86400 (one day). Expired notifications are
  removed/count as discarded; the underlying moderation audit is never deleted.
- `max-attempts`: 1–100, default 12, including the first send. Attempts and a retry
  reservation are committed before HTTP. Crashes consume an attempt, preventing
  unlimited sends across repeated restarts. Existing notices retain their original
  expiry and attempt limit when configuration changes.

HTTP 429 respects `Retry-After`; exhausted bucket headers also delay subsequent
notices. Deadlines survive restart. Network uncertainty, HTTP 408 and 5xx use
exponential backoff (five seconds to five minutes); other permanent errors discard
the notice with a counter. HTTP 401/403/404 persistently suspends the rejected route.
Fix the Discord issue and configure a **new webhook URL**: simply restarting or
reloading will not repeatedly contact that rejected URL. Its old notices expire.

Disabling an event pauses its pending sends until re-enabled or expired. Changing
the webhook URL never forwards an old backlog to the new destination. An already
in-flight send cannot be recalled; a narrowly concurrent configuration change may
arrive after dispatch. Discord is not part of the local SQL transaction: **delivery
is not exactly once**. A remotely accepted message followed by a lost response or
crash before local acknowledgement can be retried. The stable visible notice UUID
allows staff to recognize duplicates. A final uncertain attempt may expire locally
even though Discord already received it. Local audit remains authoritative.

`/edx debug` includes cached durable queued/delivered/discarded/retry/blocked counters.
Reading diagnostics performs no HTTP or database operation on the game thread.
Counters describe local delivery knowledge, not proof of what a Discord user saw.

## Verification and boundaries

Automated tests use injected transports; they do not post to any Discord channel.
They cover endpoint rejection/redaction, text escaping, mention suppression, queue
bounds, expiration, rate limits, invalid webhooks, cancellation and shutdown. A
real owner-authorized Discord post remains an external integration acceptance
step, not a completed test unless recorded separately.

Implementation follows Discord's official [webhook endpoint documentation](https://docs.discord.com/developers/resources/webhook#execute-webhook)
and [rate-limit guidance](https://docs.discord.com/developers/topics/rate-limits).
