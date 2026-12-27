import com.dravorax.essentialsdx.api.EssentialsDxApi;
import com.dravorax.essentialsdx.api.model.StoredLocation;
import com.dravorax.essentialsdx.api.service.HomeService;
import com.dravorax.essentialsdx.api.service.RtpService;
import com.dravorax.essentialsdx.api.service.TeleportService;
import com.dravorax.essentialsdx.api.service.TpaService;
import com.dravorax.essentialsdx.api.service.WarpService;
import com.dravorax.essentialsdx.region.RegionProvider;
import com.dravorax.essentialsdx.region.RegionProviderRegistry;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

/**
 * Independent, compile-only consumer of the documented EssentialsDX API.
 * Compile this unchanged against each normal/obfuscated JAR in SEPARATE output
 * directories, using Java 21 and the Spigot API/its compile dependencies:
 * javac --release 21 -proc:none -cp "PLUGIN_JAR;SPIGOT_CLASSPATH" -d OUTPUT_DIR ApiCompatibilityProbe.java
 * Do not add src/main/java or normal build/classes to the classpath: doing so
 * would hide missing or renamed classes in the artifact under verification.
 * This probe is not a plugin, has no entry point, and performs no server actions.
 */
public final class ApiCompatibilityProbe {
    private ApiCompatibilityProbe() { }

    public static Optional<EssentialsDxApi> discover(final Server server) {
        final RegisteredServiceProvider<EssentialsDxApi> registration =
                server.getServicesManager().getRegistration(EssentialsDxApi.class);
        return Optional.ofNullable(registration).map(RegisteredServiceProvider::getProvider);
    }

    /** Typed return contracts ensure all exposed service names stay linkable. */
    public static Services services(final EssentialsDxApi api) {
        return new Services(api.homes(), api.warps(), api.teleports(), api.tpa(), api.rtp(), api.regions());
    }

    public record Services(HomeService homes, WarpService warps, TeleportService teleports,
                           TpaService tpa, RtpService rtp, RegionProviderRegistry regions) { }

    public static CompletionStage<HomeService.Result> setHome(HomeService homes, Player player) {
        return homes.setAsync(player, "compile-probe");
    }
    public static CompletionStage<Boolean> deleteHome(HomeService homes, UUID owner) {
        return homes.deleteAsync(owner, "compile-probe");
    }
    public static CompletionStage<Boolean> setWarp(WarpService warps, Player player) {
        return warps.setAsync(player, "compile-probe");
    }
    public static CompletionStage<Boolean> deleteWarp(WarpService warps) {
        return warps.deleteAsync("compile-probe");
    }

    public static StoredLocation destination() {
        final StoredLocation original = new StoredLocation("world", 1, 64, 2, 90, 0, "local", null);
        return new StoredLocation(original.world(), original.x(), original.y(), original.z(),
                original.yaw(), original.pitch(), original.region(), original.server());
    }

    /** Public nested records/enums also require intact InnerClasses metadata. */
    public static TpaService.PendingRequest request(final UUID id, final UUID sender, final UUID target) {
        final TpaService.PendingRequest original = new TpaService.PendingRequest(id, sender, "sender",
                target, "target", TpaService.Direction.TO_TARGET, 1000L);
        final TpaService.Direction direction = TpaService.Direction.valueOf(original.direction().name());
        return new TpaService.PendingRequest(original.id(), original.senderId(), original.senderName(),
                original.targetId(), original.targetName(), direction, original.expiresAtEpochMilli());
    }

    public static boolean register(final RegionProviderRegistry registry, final RegionProvider provider) {
        return registry.register(provider) && registry.active() == provider && registry.unregister(provider);
    }

    /** Independent implementation checks the external-provider binary contract. */
    public static final class ProbeProvider implements RegionProvider {
        @Override public String id() { return "compile-probe"; }
        @Override public boolean available() { return true; }
        @Override public String currentRegion(final Player player) { return "local"; }
        @Override public Set<String> availableRegions() { return Set.of("local"); }
        @Override public boolean isLocal(final StoredLocation destination) { return true; }
        @Override public CompletionStage<Boolean> prepareTransfer(final Player player,
                                                                   final StoredLocation destination) {
            return CompletableFuture.completedFuture(false);
        }
    }
}
