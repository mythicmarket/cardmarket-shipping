package com.mythicmarket.cardmarketshipping.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;

/** Avsändarens namnteckning ur en bildfil bredvid programmet. Läses om vid varje etikett. */
@Component
@Slf4j
public class SignatureImage {

    private final Path file;

    public SignatureImage(@Value("${labels.signature-image:signature.png}") String file) {
        this.file = file == null || file.isBlank() ? null : Path.of(file);
    }

    /** Namnteckningen skalad till given ruta; null om filen saknas eller inte går att läsa. */
    public ZplImage fit(int maxWidth, int maxHeight) {
        if (file == null || !Files.isRegularFile(file)) {
            return null;
        }
        try {
            return ZplImage.fromFile(file, maxWidth, maxHeight);
        } catch (Exception e) {
            log.warn("Could not read signature image '{}': {}", file.toAbsolutePath(), e.getMessage());
            return null;
        }
    }
}
