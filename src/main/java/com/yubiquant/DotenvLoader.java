package com.yubiquant;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Dependency-free loader for local {@code .env} configuration.
 * Sets system properties for keys not already present in environment variables or system properties.
 * Never logs credential values.
 */
public final class DotenvLoader {

    private DotenvLoader() {}

    public static void loadIfPresent(boolean includeSpringProfile) {
        Path envPath = findDotenv();
        if (envPath == null) {
            return;
        }
        try {
            List<String> lines = Files.readAllLines(envPath);
            for (String raw : lines) {
                String line = raw.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                int eq = line.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String key = line.substring(0, eq).trim();
                String val = line.substring(eq + 1).trim();
                if ((val.startsWith("\"") && val.endsWith("\"")) || (val.startsWith("'") && val.endsWith("'"))) {
                    val = val.substring(1, val.length() - 1);
                }
                if ("SPRING_PROFILES_ACTIVE".equals(key)) {
                    if (includeSpringProfile && System.getenv(key) == null && System.getProperty("spring.profiles.active") == null) {
                        System.setProperty("spring.profiles.active", val);
                    }
                    continue;
                }
                if (System.getenv(key) == null && System.getProperty(key) == null) {
                    System.setProperty(key, val);
                }
            }
        } catch (IOException ignored) {
            // Do not fail startup if .env cannot be read
        }
    }

    private static Path findDotenv() {
        Path cur = Path.of("").toAbsolutePath();
        for (int i = 0; i < 4 && cur != null; i++) {
            Path candidate = cur.resolve(".env");
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            cur = cur.getParent();
        }
        return null;
    }
}
