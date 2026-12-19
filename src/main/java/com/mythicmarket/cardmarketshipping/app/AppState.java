package com.mythicmarket.cardmarketshipping.app;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Map;

/** Småsaker programmet minns mellan starter, i {@code minne.properties}. Inga inställningar. */
@Component
public class AppState {

    private final Path file = AppPaths.dataDir().resolve("minne.properties");

    public synchronized @Nullable String get(String name) {
        try {
            return SettingsFile.read(file).get(name);
        } catch (IOException | IllegalArgumentException e) {
            return null;
        }
    }

    public synchronized void set(String name, String value) {
        if (value.equals(get(name))) {
            return;
        }
        try {
            SettingsFile.update(file, Map.of(name, value));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
