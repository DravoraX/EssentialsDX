package com.dravorax.essentialsdx.region;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;

public final class RegionProviderRegistry {
    private final RegionProvider standalone = new StandaloneRegionProvider();
    private final AtomicReference<RegionProvider> active = new AtomicReference<>(standalone);
    private final boolean externalProvidersAllowed;

    public RegionProviderRegistry() {
        this(true);
    }

    public RegionProviderRegistry(final boolean externalProvidersAllowed) {
        this.externalProvidersAllowed = externalProvidersAllowed;
    }

    public RegionProvider active() {
        final RegionProvider provider = active.get();
        return provider.available() ? provider : standalone;
    }

    public boolean register(final RegionProvider provider) {
        Objects.requireNonNull(provider, "provider");
        if (!externalProvidersAllowed || !provider.available() || provider.id().isBlank()
                || provider.id().equalsIgnoreCase("standalone")) {
            return false;
        }
        return active.compareAndSet(standalone, provider);
    }

    public boolean unregister(final RegionProvider provider) {
        Objects.requireNonNull(provider, "provider");
        return active.compareAndSet(provider, standalone);
    }

    public void reset() {
        active.set(standalone);
    }
}
