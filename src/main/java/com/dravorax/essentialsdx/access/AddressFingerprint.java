package com.dravorax.essentialsdx.access;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Exact numeric address identity. IPv4 and IPv4-mapped IPv6 share one fingerprint. */
public final class AddressFingerprint {
    private final SecretKeySpec key;

    public AddressFingerprint(byte[] secret) {
        if (secret.length != 32) throw new IllegalArgumentException("An address fingerprint requires a 256-bit key");
        key = new SecretKeySpec(secret, "HmacSHA256");
    }

    public String digest(byte[] address) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(canonical(address)));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Address fingerprint unavailable", failure);
        }
    }

    public static boolean same(byte[] first, byte[] second) {
        return Arrays.equals(canonical(first), canonical(second));
    }

    private static byte[] canonical(byte[] address) {
        Objects.requireNonNull(address);
        if (address.length == 4) return address;
        if (address.length != 16) throw new IllegalArgumentException("Expected numeric IPv4/IPv6 address bytes");
        if (address[10] == (byte) 0xff && address[11] == (byte) 0xff
                && Arrays.equals(address, 0, 10, ZERO_PREFIX, 0, 10)) {
            return Arrays.copyOfRange(address, 12, 16);
        }
        return address;
    }

    private static final byte[] ZERO_PREFIX = new byte[10];
}
