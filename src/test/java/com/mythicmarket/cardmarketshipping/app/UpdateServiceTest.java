package com.mythicmarket.cardmarketshipping.app;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class UpdateServiceTest {

    private static Map<String, Object> release(String tag, Map<String, Object> asset) {
        return Map.of("tag_name", tag, "body", "- Nytt", "assets", List.of(Map.of("name", "annat.zip"), asset));
    }

    private static final Map<String, Object> MSI = Map.of("name", "CardmarketShipping-2.1.0.msi",
            "browser_download_url", "https://example.test/x.msi", "digest", "sha256:abc", "size", 5);

    @Test
    void offersOnlyNewerVersions() {
        assertEquals("2.1.0", UpdateService.findInstaller(release("v2.1.0", MSI), "2.0.9").version());
        assertNull(UpdateService.findInstaller(release("v2.1.0", MSI), "2.1.0"));
        assertNull(UpdateService.findInstaller(release("v2.1.0", MSI), "2.10.0"));
    }

    @Test
    void refusesInstallersWithoutAChecksum() {
        Map<String, Object> unchecked = Map.of("name", "x.msi", "browser_download_url", "https://example.test/x.msi");
        assertNull(UpdateService.findInstaller(release("v9.0.0", unchecked), "2.0.0"));
    }

    @Test
    void comparesVersionsAsNumbers() {
        assertTrue(Versions.isNewer("1.10", "1.9"));
        assertFalse(Versions.isNewer("1.9", "1.10"));
        assertFalse(Versions.isNewer("2.0", "2.0.0"));
        assertEquals("1.17", Versions.ofUserscript("// ==UserScript==\n// @name x\n// @version      1.17\n"));
    }

    @Test
    void scriptInstallsAndStartsAgain() {
        String script = UpdateService.installScript(
                Path.of("ny.msi"), Path.of("Cardmarket Shipping.exe"), Path.of("installation.log"));
        assertTrue(script.contains("msiexec /i \"ny.msi\""));
        assertTrue(script.contains("start \"\" \"Cardmarket Shipping.exe\" --background"));
    }
}
