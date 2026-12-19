package com.mythicmarket.cardmarketshipping.app;

import org.jspecify.annotations.Nullable;

import java.nio.file.Path;

/**
 * Var programmet och dess data ligger. Datamappen ligger utanför programmappen, så att en uppdatering
 * aldrig rör inställningar, namnteckning eller historik.
 */
public final class AppPaths {

    public static final String DATA_DIR_PROPERTY = "app.data-dir";

    private AppPaths() {
    }

    public static Path dataDir() {
        String override = System.getProperty(DATA_DIR_PROPERTY, System.getenv("CARDMARKET_SHIPPING_DATA"));
        if (override != null && !override.isBlank()) {
            return Path.of(override).toAbsolutePath();
        }
        String home = System.getProperty("user.home");
        if (isWindows()) {
            String appData = System.getenv("APPDATA");
            Path base = appData != null ? Path.of(appData) : Path.of(home, "AppData", "Roaming");
            return base.resolve("CardmarketShipping");
        }
        if (System.getProperty("os.name").startsWith("Mac")) {
            return Path.of(home, "Library", "Application Support", "CardmarketShipping");
        }
        return Path.of(home, ".cardmarket-shipping");
    }

    public static Path settingsFile() {
        return dataDir().resolve(".env");
    }

    /** Den installerade exe-filen, eller null när programmet körs från utvecklingsmiljön. */
    public static @Nullable Path executable() {
        String path = System.getProperty("jpackage.app-path");
        return path == null ? null : Path.of(path);
    }

    public static boolean isWindows() {
        return System.getProperty("os.name").startsWith("Windows");
    }
}
