package com.mythicmarket.cardmarketshipping.app;

import com.mythicmarket.cardmarketshipping.app.ElinRow.Zone;
import com.mythicmarket.cardmarketshipping.app.ElinService.CreatedFile;
import com.mythicmarket.cardmarketshipping.app.ElinService.Letter;
import com.mythicmarket.cardmarketshipping.app.ElinService.Overview;
import com.mythicmarket.cardmarketshipping.config.ElinSettings;
import com.mythicmarket.cardmarketshipping.config.PostNordConfig;
import com.mythicmarket.cardmarketshipping.dto.LabelRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ElinServiceTest {

    private static final Instant NOW = Instant.parse("2027-01-02T12:00:00Z");
    private static final LocalDate TODAY = LocalDate.parse("2027-01-02");

    @TempDir
    Path folder;
    private final ElinSettings settings = new ElinSettings("UX", "123456", "Åsa & Co", "https://example.com");
    private ElinService elin;

    @BeforeEach
    void start() throws Exception {
        Files.createDirectories(folder.resolve("Downloads"));
        elin = at(NOW);
    }

    private ElinService at(Instant time) {
        PostNordConfig postNord = new PostNordConfig();
        postNord.setCustomerNumber("12345678");
        postNord.setServiceLookup(Map.of(
                "Priority Letter", new PostNordConfig.ServiceEntry("UX", null),
                "Tracked Letter", new PostNordConfig.ServiceEntry("34", null)));
        return new ElinService(JsonMapper.builder().build(), settings, postNord, Clock.fixed(time, ZoneOffset.UTC),
                folder, folder.resolve("Downloads"));
    }

    private void print(String orderId, String country, int maxGrams, Integer letterGrams) {
        elin.count(new LabelRequest("Köpare " + orderId, null, null, "Gatan 1", null, "11111", "Ort", country,
                orderId, maxGrams, "Priority Letter", null, letterGrams));
    }

    private Letter waiting(String orderId) {
        return elin.overview().letters().stream().filter(letter -> letter.orderId().equals(orderId))
                .findFirst().orElseThrow();
    }

    @Test
    void lettersEndUpOnTheRightRow() {
        print("1", "Sweden", 50, 17);
        print("2", "Sweden", 50, 50);
        print("3", "Sweden", 50, 51);
        print("4", "Germany", 20, null); // gammalt userscript: Cardmarkets maxvikt
        print("5", "Czech Republic", 100, 100);
        print("6", "United Kingdom", 50, 50);
        print("7", "Japan", 50, 50);
        elin.count(new LabelRequest("Spårad", null, null, "Gatan 1", null, "11111", "Ort", "Germany", "8", 50,
                "Tracked Letter", null, null));

        assertEquals(List.of("SWEDEN 50 2", "SWEDEN 100 1", "EU 50 1", "EU 100 1", "EUROPE 50 1", "WORLD 50 1"),
                elin.overview().rows().stream()
                        .map(row -> row.zone() + " " + row.maxGrams() + " " + row.count()).toList());
        assertEquals(7, elin.overview().count());
    }

    @Test
    void theFileFollowsTheSchema() throws Exception {
        print("1", "Sweden", 50, 50);
        print("2", "Sweden", 50, 50);
        print("3", "Norway", 50, 100);

        CreatedFile file = elin.create(TODAY.plusDays(1));

        assertEquals(3, file.count());
        assertEquals("""
                <?xml version="1.0" encoding="utf-8"?>
                <foljesedlar>
                  <foljesedel>
                    <kundnr>12345678</kundnr>
                    <inlkundnr>12345678</inlkundnr>
                    <kontaktperson>Åsa &amp; Co</kontaktperson>
                    <ssid>123456</ssid>
                    <inldatum>20270103</inldatum>
                    <foljesedelrad>
                      <artikelkod>100</artikelkod>
                      <artikelnr>50</artikelnr>
                      <styckvikt>0</styckvikt>
                      <antal>2</antal>
                    </foljesedelrad>
                    <foljesedelrad>
                      <artikelkod>2003376</artikelkod>
                      <artikelnr>100</artikelnr>
                      <styckvikt>0</styckvikt>
                      <antal>1</antal>
                    </foljesedelrad>
                  </foljesedel>
                </foljesedlar>
                """, Files.readString(Path.of(file.folder()).resolve(file.name())));
        assertTrue(elin.overview().letters().isEmpty());
    }

    @Test
    void lettersLeftOutWaitForTheNextFile() throws Exception {
        print("1", "Sweden", 50, 50);
        print("2", "Sweden", 50, 50);
        elin.change(waiting("2").id(), 100, false);
        assertEquals(1, elin.create(TODAY).count());

        elin = at(NOW.plusSeconds(60)); // omstart
        Letter left = elin.overview().letters().getFirst();
        assertEquals("2", left.orderId());
        assertEquals(100, left.maxGrams());
        assertEquals(0, elin.overview().count());
        assertThrows(IllegalStateException.class, () -> elin.create(TODAY));
    }

    @Test
    void anOrderPrintedTwiceIsCountedOnce() throws Exception {
        print("1", "Sweden", 50, 50);
        print("1", "Sweden", 50, 100);
        assertEquals(1, elin.overview().count());
        assertEquals(100, waiting("1").maxGrams());

        CreatedFile file = elin.create(TODAY);
        print("1", "Sweden", 50, 100);
        assertEquals(0, elin.overview().count());
        assertEquals(file.name(), waiting("1").repeats());
    }

    @Test
    void undoPutsTheLettersBackOnce() throws Exception {
        print("1", "Sweden", 50, 50);
        print("2", "Denmark", 50, 50);
        CreatedFile file = elin.create(TODAY);
        print("1", "Sweden", 50, 50);

        elin.undo();

        Overview overview = elin.overview();
        assertEquals(2, overview.letters().size());
        assertEquals(2, overview.count());
        assertNull(overview.lastFile());
        assertFalse(Files.exists(Path.of(file.folder()).resolve(file.name())));
    }

    @Test
    void saysWhatIsMissing() {
        print("1", "Sweden", 50, 50);
        settings.setSsid("");
        assertEquals(List.of("inlämningsställets nummer (6 siffror)"), elin.overview().missing());
        assertThrows(IllegalStateException.class, () -> elin.create(TODAY));
        settings.setSsid("123456");
        assertThrows(IllegalArgumentException.class, () -> elin.create(TODAY.minusDays(1)));
        assertEquals(1, elin.overview().count());
    }

    @Test
    void anUnknownCountryNeverStopsTheLabel() {
        assertDoesNotThrow(() -> print("1", "Atlantis", 50, 50));
        assertTrue(elin.overview().letters().isEmpty());
    }

    @Test
    void aDamagedFileIsKept() throws Exception {
        Files.writeString(folder.resolve("elin.json"), "{trasig");
        elin = at(NOW);
        print("1", "Sweden", 50, 50);
        assertEquals(1, elin.overview().count());
        assertEquals("{trasig", Files.readString(folder.resolve("elin.json.trasig")));
        assertEquals(Zone.SWEDEN, waiting("1").zone());
    }
}
