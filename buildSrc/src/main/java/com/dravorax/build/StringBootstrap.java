package com.dravorax.build;

import java.lang.invoke.MethodHandles;
import java.nio.ByteBuffer;
import java.util.Base64;

/** This class is copied into each packaged plugin under its own namespace. */
public final class StringBootstrap {
    private StringBootstrap() {
    }

    public static String decode(MethodHandles.Lookup caller, String name, Class<?> type, String payload, int seed) {
        byte[] bytes = Base64.getDecoder().decode(payload);
        char[] text = new char[bytes.length / Character.BYTES];
        ByteBuffer.wrap(bytes).asCharBuffer().get(text);
        mask(text, seed);
        return new String(text).intern();
    }

    static void mask(char[] text, int seed) {
        int state = seed;
        for (int index = 0; index < text.length; index++) {
            state = Integer.rotateLeft(state * 1664525 + 1013904223, 7);
            text[index] = (char) (text[index] ^ state);
        }
    }
}
