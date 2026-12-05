package com.yubiquant.engine;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Engine identity and the one hashing primitive used everywhere (pure, no I/O). */
public final class EngineInfo {
    /** Included in every audit record and every hash. Bump on any change that alters numeric output. */
    public static final String ENGINE_VERSION = "1.0.0";

    private EngineInfo() {}

    public static String sha256Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
