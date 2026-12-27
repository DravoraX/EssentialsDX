# EssentialsDX 0.4.3-beta.3 native test follow-up

The tests use the published standalone JAR with SHA-256
`c3a9676614f18972807a97374d97454164ef6389c89d2425044fefc667442096`
and disposable 1.21.11 loopback servers with the built-in SQLite economy.

## Confirmed issues

On Purpur, the seller selected four diamonds in `/sell` and saw $400. A
second player applied a reviewed reload after changing `DIAMOND` from $100
to $50 in `modules/economy/sell-prices.yml`. The same sale window still showed
$400. Confirming it removed all four diamonds and credited $200. The harness
verified the completed sale, successful credit, matching saved inventory
receipt, and balance change from $100 to $300. The expected behavior is to
refresh the quote and require confirmation of the new price before making a sale.

The reload GUI rejected a stale review and showed the correct changed file,
`modules/kits/definitions.yml`. The error card used setup-wizard wording and
directed the admin to reopen Setup even though they were using Reload Config.

## Passing checks

- On Folia, eight confirm clicks on each menu produced one $400 sale credit
  and one $9 kit charge. With full storage, boots equipped and three stacks
  queued. Those 18 items were collected once. A second collection left the
  vault empty. The sell preview also preserved all items through logout, and
  protected item metadata and the empty cursor survived the completed sale.
  The stopped server's player data and both SQLite ledgers matched the results.
- Folia rejected a different administrator's attempt to confirm the first
  administrator's restart. Cancelling during the countdown kept both players
  online. The subsequent restart sent both regions all five countdown numbers
  and the final title. Java exited cleanly and a local supervisor relaunched
  it once. The player rejoined with the $2,500 balance and used the saved home.
  This exercised the local external-supervisor path. Pterodactyl remains
  outside this run.
- Paper enforced the temporary ban, temporary mute and freeze before and
  after a forced Java exit. The ban preserved its appeal reference and the
  warning remained visible. After three revocations and a clean restart,
  login, broadcast chat, and teleport were accepted. SQLite retained all
  four issue entries and all three revocation entries. Integrity and
  foreign-key checks passed.
- Purpur rejected malformed kit YAML, named the file, and left the live
  $9 kit confirmation usable. It also rejected a reload review after a
  second file edit. Successfully applying the reviewed $31 price then
  blocked the outstanding $9 confirmation without a grant or charge. A
  newly opened confirmation displayed and charged $31 once. The saved
  ledgers contained the two expected grants and debits. The backup retained
  the $9 definition while the live file contained $31.

## Evidence

The completed Folia receipts are `clicks/clicks-folia-1794986855502-result.json`
and `restart/restart-1794986606277/result.json` under `private/followup-beta3`.
The Purpur sale observation and exact before/after steps are in
`reload/reload-sell-1794986926705/events.jsonl`.
The moderation receipt is `moderation/moderation-1794987230396/result.json`.
The kit reload receipt is `reload/reload-kits-1794987416514/result.json`.
The early runs retain their harness errors. The completed receipts above
record the corrected runs, and the stale sale remains a failed product check.
