package com.mythicmarket.cardmarketshipping.app;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Versioner före 2.0 låg i en uppackad mapp med {@code .env} och {@code signature.png} bredvid exe-filen.
 * Första gången nya programmet startar kopieras de hit. Den gamla mappen rörs inte.
 */
public final class LegacyImport {

    private LegacyImport() {
    }

    public static @Nullable Path run(Path dataDir, List<Path> candidates) throws IOException {
        if (Files.exists(dataDir.resolve(".env"))) {
            return null;
        }
        for (Path folder : candidates) {
            Path settings = folder.resolve(".env");
            if (!Files.isRegularFile(settings)
                    || !SettingsFile.read(settings).containsKey("POSTNORD_API_KEY")) {
                continue;
            }
            Files.createDirectories(dataDir);
            Path signature = folder.resolve("signature.png");
            if (Files.isRegularFile(signature) && !Files.exists(dataDir.resolve("signature.png"))) {
                Files.copy(signature, dataDir.resolve("signature.png"));
            }
            // Sist: när .env finns räknas flytten som klar.
            Files.copy(settings, dataDir.resolve(".env"));
            return folder;
        }
        return null;
    }

    public static List<Path> defaultCandidates() {
        Path home = Path.of(System.getProperty("user.home"));
        return List.of(
                Path.of("").toAbsolutePath(),
                home.resolve("Downloads").resolve("CardmarketShipping"),
                home.resolve("Desktop").resolve("CardmarketShipping"));
    }
}
