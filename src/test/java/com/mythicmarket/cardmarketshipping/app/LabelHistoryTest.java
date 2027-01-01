package com.mythicmarket.cardmarketshipping.app;

import com.mythicmarket.cardmarketshipping.app.LabelHistory.Entry;
import com.mythicmarket.cardmarketshipping.app.LabelHistory.Outcome;
import com.mythicmarket.cardmarketshipping.dto.GeneratedLabel;
import com.mythicmarket.cardmarketshipping.dto.LabelRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class LabelHistoryTest {

    private static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");

    @TempDir
    Path folder;

    private LabelHistory at(Instant time) {
        return new LabelHistory(JsonMapper.builder().build(), folder, Clock.fixed(time, ZoneOffset.UTC));
    }

    private static LabelRequest order(String id) {
        return new LabelRequest("Åsa", null, null, "Gatan 1", null, "11111", "Örebro", "Sweden", id, 50,
                "Priority Letter", null, null);
    }

    @Test
    void labelsCanBePrintedAgainAfterARestart() throws Exception {
        byte[] zpl = "^XA^XZ".getBytes();
        at(NOW).add(order("1"), new GeneratedLabel(zpl, "UX1SE"), false, Outcome.PRINTED, null);
        at(NOW).add(order("2"), null, false, Outcome.FAILED, "nej");

        LabelHistory restarted = at(NOW);
        assertEquals("2", restarted.recent(10).getFirst().orderId());
        assertNull(restarted.zpl(restarted.recent(10).getFirst()));
        Entry printed = restarted.recent(10).getLast();
        assertEquals("UX1SE", printed.trackingNumber());
        assertArrayEquals(zpl, restarted.zpl(printed));
    }

    @Test
    void oldLabelsAreDeletedWithTheirFiles() throws Exception {
        at(NOW).add(order("1"), new GeneratedLabel(new byte[]{1}, null), false, Outcome.PRINTED, null);
        assertTrue(at(NOW.plus(LabelHistory.KEEP).plus(Duration.ofMinutes(1))).recent(10).isEmpty());
        try (var files = Files.list(folder.resolve("etiketter"))) {
            assertEquals(0, files.count());
        }
    }

    @Test
    void aDamagedFileDoesNotStopTheProgram() throws Exception {
        Files.writeString(folder.resolve("historik.json"), "{trasig");
        assertTrue(at(NOW).recent(10).isEmpty());
    }
}
