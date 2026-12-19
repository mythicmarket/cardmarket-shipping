package com.mythicmarket.cardmarketshipping.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SettingsFileTest {

    @TempDir
    Path folder;

    @Test
    void keepsCommentsOrderAndUnknownLines() throws Exception {
        Path file = folder.resolve(".env");
        Files.writeString(file, "# Avsändare\r\nSENDER_NAME=Gammal\r\nEGEN=kvar\r\n# SENDER_CITY=exempel\r\n");

        SettingsFile.update(file, Map.of("SENDER_NAME", "Åsa & Söner"));
        SettingsFile.update(file, Map.of("SENDER_CITY", "Örebro"));

        assertEquals(List.of("# Avsändare", "SENDER_NAME=Åsa & Söner", "EGEN=kvar", "# SENDER_CITY=exempel",
                "SENDER_CITY=Örebro"), Files.readAllLines(file));
        assertEquals("Åsa & Söner", SettingsFile.read(file).get("SENDER_NAME"));
    }

    @Test
    void valuesSurviveTheRoundTrip() throws Exception {
        Path file = folder.resolve("ny").resolve(".env");
        Map<String, String> values = Map.of("A", "C:\\bilder\\namn.png", "B", "a=b#c:d", "C", "", "D", "&labelType=small");
        SettingsFile.update(file, values);
        assertEquals(values, SettingsFile.read(file));
    }

    @Test
    void aLineBreakCannotAddASetting() throws Exception {
        Path file = folder.resolve(".env");
        SettingsFile.update(file, Map.of("SENDER_NAME", "x\nPOSTNORD_URL=https://evil.example"));
        assertEquals(1, SettingsFile.read(file).size());
    }

    @Test
    void importsTheOldFolderOnce() throws Exception {
        Path old = Files.createDirectories(folder.resolve("gammal"));
        Path data = folder.resolve("data");
        Files.writeString(old.resolve(".env"), "POSTNORD_API_KEY=abc\n");
        Files.writeString(old.resolve("signature.png"), "bild");

        assertEquals(old, LegacyImport.run(data, List.of(folder.resolve("finns-inte"), old)));
        assertEquals("abc", SettingsFile.read(data.resolve(".env")).get("POSTNORD_API_KEY"));
        assertTrue(Files.exists(data.resolve("signature.png")));
        assertTrue(Files.exists(old.resolve(".env")), "den gamla mappen ska vara orörd");
        assertNull(LegacyImport.run(data, List.of(old)));
    }

    @Test
    void ignoresEnvFilesFromOtherPrograms() throws Exception {
        Files.writeString(folder.resolve(".env"), "DATABASE_URL=x\n");
        assertNull(LegacyImport.run(folder.resolve("data"), List.of(folder)));
    }
}
