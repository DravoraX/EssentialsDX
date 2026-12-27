package com.dravorax.essentialsdx.regional;

import com.dravora.multiregion.api.ApiVersion;
import com.dravora.multiregion.api.DravoraMultiRegionApi;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Path;

/** Runs in a child process that sees the genuine API 1.2 JAR instead of API 1.5. */
final class RegionalLegacyLinkageProbe {
    public static void main(String[] args) throws Exception {
        Path expectedSdk = Path.of(args[0]);
        Path actualSdk = Path.of(DravoraMultiRegionApi.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI()).toRealPath();
        if (!expectedSdk.equals(actualSdk) || !ApiVersion.CURRENT.equals(new ApiVersion(1, 2))) {
            throw new AssertionError("Probe is not running with the original private API 1.2");
        }
        var classLoader = DravoraMultiRegionApi.class.getClassLoader();
        try {
            Class.forName("com.dravora.multiregion.api.network.TeleportRequestService", false, classLoader);
            throw new AssertionError("The legacy classpath unexpectedly contains API 1.5");
        } catch (ClassNotFoundException expected) {
            // Confirm the newer API cannot satisfy linkage accidentally.
        }

        DravoraMultiRegionApi legacy = (DravoraMultiRegionApi) Proxy.newProxyInstance(classLoader,
                new Class<?>[]{DravoraMultiRegionApi.class}, (proxy, method, arguments) -> {
                    return switch (method.getName()) {
                        case "apiVersion" -> ApiVersion.CURRENT;
                        case "requireCompatible" -> InvocationHandler.invokeDefault(proxy, method, arguments);
                        default -> throw new AssertionError("Unexpected startup API call " + method.getName());
                    };
                });
        if (RegionalApiContract.require(legacy, false) != legacy) {
            throw new AssertionError("Legacy mode did not retain the older API service");
        }
        try {
            RegionalApiContract.require(legacy, true);
            throw new AssertionError("Network mode accepted an API 1.2 worker");
        } catch (IllegalStateException expected) {
            // LinkageError would escape and fail here instead of refusing network startup.
        }

        // Bukkit reflects the listener entry point. Resolve members of both baseline classes.
        for (Class<?> type : new Class<?>[]{RegionalEssentialsDxPlugin.class, RegionalTravel.class}) {
            type.getDeclaredMethods();
            type.getDeclaredConstructors();
            type.getDeclaredFields();
        }
        System.out.println("Legacy regional linkage verified");
    }

    private RegionalLegacyLinkageProbe() { }
}
