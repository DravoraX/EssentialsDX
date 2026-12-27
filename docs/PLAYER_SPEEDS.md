# Independent persistent player speeds

Added in the 0.2.7 source. `/walkspeed <1-10|reset> [player]` and
`/flyspeed <1-10|reset> [player]` change separate preferences. `/speed` keeps its
existing mode selection: flight when the target is currently flying, otherwise
walking. Level 2 walking and level 1 flight are Minecraft defaults. Commands do
not grant flight or change game mode. `reset` removes only the selected preference.

Configure `modules/utility/speeds.yml`; command switches stay in the utility
module's `config.yml`. Commands require their separate base and `.others` nodes.
After a durable save, permissions/module state are checked again before applying
on the target owner. A revoked grant can leave an already committed preference
saved but unapplied to that session; it is not silently erased. Defaults also
require the appropriate player permission at restoration time. There is no live
permission polling. A saved mode without permission is reset to its capped vanilla
default at join, because Minecraft can also persist ability speeds; merely skipping
our restore would leave that native value in place. Unrelated modes are untouched.
There is no promise of zero delay between cross-region authorization
and mutation; the existing short-lived owner authorization contract applies.

Preferences use local `modules/utility/data/speeds.sqlite`, WAL/FULL, an exclusive
ownership lock, cached join-time reads and a single admitted async writer. Each
change writes one row, not a full profile snapshot. Only commit-successful values
publish to the cache; a busy/failed save cannot produce a success message. An
uncertain commit acknowledgement pauses storage until restart/review. A
disconnect after admission does not discard the save. Only saved modes are
restored; other speed plugins may replace values afterward.

Restoration and persistence can be disabled independently. Set
`restore-requires-permission: false` only if owners intentionally want staff-assigned
preferences restored for players without speed-command grants. Disabled utility
or all applicable speed commands still prevents restore. New maximum levels cap
future joins/commands; reload does not forcibly change existing online speeds.

This database is single-server, not a shared network preference store. Stop before
copying its data folder (including any SQLite sidecars). `/edx storage backup`
backs up the economy ledger only. Do not downgrade while retaining newer schema
data, share the SQLite file over a network drive or delete recovery files to
silence startup errors. Keep staging backups and test restoration.
