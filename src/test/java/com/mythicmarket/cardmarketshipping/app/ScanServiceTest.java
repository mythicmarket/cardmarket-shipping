package com.mythicmarket.cardmarketshipping.app;

import com.mythicmarket.cardmarketshipping.app.ScanService.Handoff;
import com.mythicmarket.cardmarketshipping.app.ScanService.Overview;
import com.mythicmarket.cardmarketshipping.app.ScanService.Request;
import com.mythicmarket.cardmarketshipping.app.ScanService.Sent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ScanServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-20T11:00:00Z");
    private static final Request NM = new Request("QQ3", "NM", false, "EN", null);

    @TempDir
    Path temp;
    private Path folder;
    private ScanService scans;

    /** Minnet utan fil, så att testerna inte delar något. */
    private static final class Memory extends AppState {
        private final Map<String, String> values = new HashMap<>();

        @Override
        public synchronized String get(String name) {
            return values.get(name);
        }

        @Override
        public synchronized void set(String name, String value) {
            values.put(name, value);
        }
    }

    @BeforeEach
    void start() throws IOException {
        folder = Files.createDirectories(temp.resolve("skannat"));
        scans = new ScanService(new Memory(), temp.resolve("zip"), "https://kortscan.vercel.app/", false, 8081,
                Clock.fixed(NOW, ZoneOffset.UTC));
        scans.setFolder(folder.toString());
    }

    private void scan(String prefix, int count, Instant saved) throws IOException {
        for (int i = 1; i <= count; i++) {
            Path file = folder.resolve("%s_%04d.jpg".formatted(prefix, i));
            Files.writeString(file, prefix + i);
            Files.setLastModifiedTime(file, FileTime.from(saved));
        }
    }

    @Test
    void aBatchGoesToScrollRackAndTheFolderIsEmptiedWhenItHasArrived() throws IOException {
        scan("QQ3", 3, NOW.minusSeconds(60));
        Overview before = scans.overview();
        assertEquals(3, before.count());
        assertEquals("QQ3_0001.jpg", before.first());
        assertEquals("QQ3_0003.jpg", before.last());
        assertEquals("QQ3", before.suggestion());
        assertEquals("NM", before.condition());
        assertEquals("", before.browser());

        Sent sent = scans.send(new Request(" QQ3 ", "EX", true, "DE", "brave"));

        assertEquals("QQ3_0003", sent.name());
        assertTrue(sent.url().matches("https://kortscan\\.vercel\\.app/#/hamta\\?t=[0-9a-f]{32}&p=8081"), sent.url());
        String token = sent.url().replaceAll(".*t=([0-9a-f]+).*", "$1");
        Handoff handoff = scans.handoff(token);
        assertNotNull(handoff);
        assertEquals("EX", handoff.condition());
        assertTrue(handoff.foil());
        assertEquals("DE", handoff.lang());
        assertTrue(Files.size(handoff.zip()) > 0);
        assertNull(scans.handoff("fel"));
        // Inget flyttas förrän Scroll Rack har sparat batchen.
        assertEquals(3, scans.overview().count());
        assertEquals("QQ3_0003", scans.overview().waiting().name());

        assertTrue(scans.done(token));

        Overview after = scans.overview();
        assertEquals(0, after.count());
        assertNull(after.waiting());
        assertEquals("QQ3_0003", after.lastSent().name());
        assertEquals("EX", after.condition());
        assertTrue(after.foil());
        assertEquals("DE", after.lang());
        assertEquals("brave", after.browser());
        assertTrue(Files.exists(folder.resolve("Skickade").resolve("QQ3_0003").resolve("QQ3_0002.jpg")));
        assertFalse(Files.exists(handoff.zip()));
        assertNull(scans.handoff(token));
        assertFalse(scans.done(token));
    }

    @Test
    void theNextSeriesIsSuggestedWhenTheScannerKeepsItsOldName() throws IOException {
        scan("QQ3", 2, NOW.minusSeconds(60));
        scans.done(token(scans.send(NM)));

        // Skannerprogrammet står kvar på QQ3: det är redan skickat, så nästa i tur föreslås.
        scan("QQ3", 2, NOW.minusSeconds(30));
        assertEquals("QQ4", scans.overview().suggestion());
        scans.done(token(scans.send(new Request("QQ4", "NM", false, "EN", null))));

        scan("QQ3", 2, NOW.minusSeconds(20));
        assertEquals("QQ5", scans.overview().suggestion());

        // Ett nytt serienamn valt i skannerprogrammet gäller före turordningen.
        Files.delete(folder.resolve("QQ3_0001.jpg"));
        Files.delete(folder.resolve("QQ3_0002.jpg"));
        scan("R1", 2, NOW.minusSeconds(10));
        assertEquals("R1", scans.overview().suggestion());

        // Ett namn som inte är en serie föreslås aldrig.
        Files.delete(folder.resolve("R1_0001.jpg"));
        Files.delete(folder.resolve("R1_0002.jpg"));
        scan("Dokument", 2, NOW.minusSeconds(10));
        assertEquals("QQ5", scans.overview().suggestion());
    }

    @Test
    void wrongChoicesAreTurnedAwayBeforeAnythingIsPacked() throws IOException {
        assertThrows(IllegalArgumentException.class, () -> scans.send(NM), "tom mapp");
        scan("QQ3", 1, NOW.minusSeconds(60));
        assertThrows(IllegalArgumentException.class, () -> scans.send(new Request("QQ_3", "NM", false, "EN", null)));
        assertThrows(IllegalArgumentException.class, () -> scans.send(new Request("", "NM", false, "EN", null)));
        assertThrows(IllegalArgumentException.class, () -> scans.send(new Request("QQ3", "Nära mint", false, "EN", null)));
        assertThrows(IllegalArgumentException.class, () -> scans.send(new Request("QQ3", "NM", false, "svenska", null)));
        assertThrows(IllegalArgumentException.class, () -> scans.setFolder(temp.resolve("finns-inte").toString()));
        assertNull(scans.overview().waiting());
    }

    @Test
    void sendingAgainReplacesTheBatchThatWasNeverFetched() throws IOException {
        scan("QQ3", 2, NOW.minusSeconds(60));
        String first = token(scans.send(NM));
        Path firstZip = scans.handoff(first).zip();

        String second = token(scans.send(NM));

        assertNotEquals(first, second);
        assertNull(scans.handoff(first));
        assertFalse(Files.exists(firstZip));
        assertFalse(scans.done(first));
        assertEquals(2, scans.overview().count());
        assertTrue(scans.done(second));
    }

    @Test
    void onlyANewlySavedBatchCountsAsFresh() throws IOException {
        scan("QQ3", 2, NOW.minusSeconds(600));
        assertFalse(scans.look(), "det som låg där vid start är inte nytt");
        assertFalse(scans.look());
        assertFalse(scans.overview().fresh());

        scan("QQ4", 2, NOW.minusSeconds(1));
        assertFalse(scans.look(), "sparas fortfarande");

        scan("QQ4", 2, NOW.minusSeconds(10));
        assertTrue(scans.look());
        assertTrue(scans.overview().fresh());
        assertFalse(scans.look(), "sägs bara en gång");

        scans.done(token(scans.send(new Request("QQ4", "NM", false, "EN", null))));
        assertFalse(scans.look(), "att vi själva tömde mappen är ingen ny batch");
        assertFalse(scans.overview().fresh());
    }

    private static String token(Sent sent) {
        return sent.url().replaceAll(".*t=([0-9a-f]+).*", "$1");
    }
}
