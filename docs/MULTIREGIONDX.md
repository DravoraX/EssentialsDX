# MultiRegionDX and regions

Use the 0.4.3 regional JAR
on managed workers. It supports the private API 1.2 baseline and optional API 1.5
network travel. Stage API 1.5 with the matching runtime before enabling it on a
live network. See the [regional setup guide](MULTIREGION.md) for PostgreSQL storage,
provider selection, safe travel and the coordinated control-plane hotfix.
Keep the compile-only API JAR in the development toolchain and install one
EssentialsDX variant per server.

## Ordinary standalone servers

The normal JAR keeps homes, warps, spawn, back, TPA and RTP inside the current
Bukkit server. It does not become a MultiRegionDX worker by detecting a plugin
name. Never use this local player-store variant on a worker: startup refuses
that combination. Spigot uses standalone mode; the supplied MultiRegionDX runtime
targets Paper/Folia/Purpur.

## Legacy standalone provider API

The standalone `EssentialsDxApi.regions()` / `RegionProvider` extension remains
available for existing local integrations. Its optional `StoredLocation` region
and server metadata is distinct from the private API's logical managed-world
destinations and fenced authority. Registering a legacy provider does not add
the regional variant's durability, worker readiness or transfer protocol.

The regional entry point does not start the local YAML home/warp/profile stores.
Its optional shared homes/warps services implement their actual typed capabilities;
other stateful modules need their own reviewed adapters. Installing both JARs
cannot supply those missing capabilities.
