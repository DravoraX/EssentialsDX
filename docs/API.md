# Developer API

The API is available from Bukkit's services manager after EssentialsDX enables:

```java
RegisteredServiceProvider<EssentialsDxApi> registration =
        Bukkit.getServicesManager().getRegistration(EssentialsDxApi.class);
if (registration != null) {
    EssentialsDxApi api = registration.getProvider();
}
```

`EssentialsDxApi` exposes `HomeService`, `WarpService`, `TeleportService`, `TpaService`, `RtpService`, and `RegionProviderRegistry`. `StoredLocation` is immutable, validates finite coordinates, resolves local worlds safely, and carries optional future region/server routing metadata.

From 0.2.9, use `HomeService.setAsync/deleteAsync` and
`WarpService.setAsync/deleteAsync`. Built-in providers stage and save before
publishing; a successful stage signifies the committed write. Call Player setters
on that player's owner, and never block a tick thread waiting for completion.
Default interface implementations fail explicitly when a third-party provider
does not support the new asynchronous contract.

Legacy synchronous symbols remain but are deprecated. Built-in `set(Player, ...)`
methods now reject before mutation on **every thread**: a tick cannot block on disk,
and a worker cannot safely inspect native Player state. Legacy primitive deletes
are durable **worker-only** and reject server tick threads. Migration batches commit
once before publishing. This intentional behavior change requires API consumers
to adopt the asynchronous setters before upgrading.

## Thread ownership and completion

Invoke player-facing methods on that player's owning entity thread on Folia, or the main server thread on Paper/Spigot/Purpur. This includes home/warp creation, teleport requests and cancellation, RTP requests/cooldown checks, and TPA methods that accept a `Player`. These methods may read location or permissions immediately; returning a completion stage does not make their entry points safe to call from arbitrary worker threads. A TPA request belongs on the sender's entity thread; acceptance/denial belongs on the recipient's entity thread. Do not use that context to read unrelated mutable state from the other player.

Teleport and RTP methods return `CompletionStage<Boolean>`. Never block a tick thread waiting for them. A stage can complete immediately or on an entity, region, worker, or provider callback thread; its continuations have no guaranteed Bukkit ownership context. Reschedule any follow-up player/world work to its owning scheduler, including work in `thenAccept` or `whenComplete`.

The built-in teleport coordinator checks the supplied `BooleanSupplier` guard before beginning transfer and again immediately before local native movement, on the player's entity/main thread. Keep this guard fast and side-effect-free. The interface's default guarded overload only evaluates the guard once at entry before delegating to a provider's three-argument method. A custom `TeleportService` must override that overload to provide equivalent delayed revalidation. Command permissions associated with built-in reason names are checked by the built-in coordinator; an arbitrary third-party reason does not automatically imply a permission policy.

Cancellation can stop pending countdowns, validation, and RTP preparation. It cannot undo a native teleport or external handoff that has already started. In that state, `cancel(Player)` may return `false`; during shutdown a result may report failure while native movement already in progress cannot be rolled back. Do not treat a failed/cancelled result as proof that a player never moved.

## Provider responsibilities

GUI confirmation uses `TpaService.acceptReviewed` and `denyReviewed` with the immutable `PendingRequest` that the player actually reviewed. Custom TPA providers must implement these methods atomically, checking request identity, recipient, complete reviewed data, expiration, and pending state. Never substitute a newer request with the same sender name. The default implementations intentionally return `Optional.empty()` and leave requests untouched; implementing only name-based acceptance/denial does not enable safe GUI confirmation.

`RegionProvider` is the extension point for a verified distributed-region system. Providers must be thread-safe, preserve entity/region ownership, never retain players indefinitely, complete every returned stage, fail closed when a region disappears, and unregister on disable. A non-local provider owns the actual handoff; the coordinator does not perform a second local teleport after its stage completes.

No public custom events are included in this release. Use completion stages for teleport outcomes and the Bukkit services contract for capability discovery.

## Stability

The package is an initial `0.x` API. Source and binary compatibility are not guaranteed until 1.0. Service boundaries and immutable models are intended to stabilize first; implementation classes outside `com.dravorax.essentialsdx.api` and the explicit `region` provider types are internal and may change.

PlaceholderAPI integration exposes six read-only placeholders documented in the README. Placeholder callbacks read concurrent caches/configuration only and do not touch remote entity state.
