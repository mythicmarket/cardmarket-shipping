package com.mythicmarket.cardmarketshipping.app;

import com.mythicmarket.cardmarketshipping.dto.GeneratedLabel;
import com.mythicmarket.cardmarketshipping.dto.LabelRequest;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * De senaste etiketterna, så att de går att skriva ut igen utan en ny bokning. Innehåller köparnas namn
 * och adress (i ZPL-filen), därför rensas allt efter 30 dagar.
 * Ett fel här får aldrig stoppa en etikett som redan är bokad.
 */
@Component
@Slf4j
public class LabelHistory {

    static final Duration KEEP = Duration.ofDays(30);
    static final int MAX_ENTRIES = 500;

    public enum Outcome { PRINTED, SENT_TO_BROWSER, FAILED }

    /** Tidpunkter som text (ISO), {@code error} bara när något gick fel. */
    public record Entry(String id, String time, String orderId, String recipient, String city, String country,
                        String service, @Nullable String trackingNumber, boolean testMode, Outcome outcome,
                        @Nullable String error) {

        public Entry withOutcome(Outcome newOutcome, @Nullable String newError) {
            return new Entry(id, time, orderId, recipient, city, country, service, trackingNumber, testMode,
                    newOutcome, newError);
        }
    }

    private final ObjectMapper json;
    private final Clock clock;
    private final Path file;
    private final Path labelFolder;
    private final List<Entry> entries = new ArrayList<>();

    @org.springframework.beans.factory.annotation.Autowired
    public LabelHistory(ObjectMapper json) {
        this(json, AppPaths.dataDir(), Clock.systemUTC());
    }

    LabelHistory(ObjectMapper json, Path dataDir, Clock clock) {
        this.json = json;
        this.clock = clock;
        this.file = dataDir.resolve("historik.json");
        this.labelFolder = dataDir.resolve("etiketter");
        if (Files.isRegularFile(file)) {
            try {
                entries.addAll(json.readValue(Files.readString(file), new TypeReference<List<Entry>>() {
                }));
            } catch (Exception e) {
                log.warn("Could not read label history, starting over: {}", e.getMessage());
            }
        }
    }

    /** Nyast först. */
    public synchronized List<Entry> recent(int limit) {
        removeOld();
        return List.copyOf(entries.subList(0, Math.min(limit, entries.size())));
    }

    public synchronized Optional<Entry> find(String id) {
        return entries.stream().filter(entry -> entry.id().equals(id)).findFirst();
    }

    public synchronized void add(LabelRequest request, @Nullable GeneratedLabel label, boolean testMode,
                                 Outcome outcome, @Nullable String error) {
        try {
            Entry entry = new Entry(UUID.randomUUID().toString(), Instant.now(clock).toString(), request.orderId(),
                    request.buyerName(), request.city(), request.countryName(), request.serviceType(),
                    label == null ? null : label.trackingNumber(), testMode, outcome, error);
            if (label != null) {
                Files.createDirectories(labelFolder);
                Files.write(zplFile(entry.id()), label.zpl());
            }
            entries.addFirst(entry);
            removeOld();
            save();
        } catch (Exception e) {
            log.warn("Could not save label history for orderId={}", request.orderId(), e);
        }
    }

    public synchronized void update(Entry changed) {
        entries.replaceAll(entry -> entry.id().equals(changed.id()) ? changed : entry);
        try {
            save();
        } catch (Exception e) {
            log.warn("Could not save label history", e);
        }
    }

    /** Etiketten som den skrevs ut, eller null när bokningen misslyckades. */
    public byte @Nullable [] zpl(Entry entry) throws IOException {
        Path label = zplFile(entry.id());
        return Files.isRegularFile(label) ? Files.readAllBytes(label) : null;
    }

    private Path zplFile(String id) {
        return labelFolder.resolve(id + ".zpl");
    }

    private void removeOld() {
        Instant limit = Instant.now(clock).minus(KEEP);
        List<Entry> old = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            if (i >= MAX_ENTRIES || Instant.parse(entries.get(i).time()).isBefore(limit)) {
                old.add(entries.get(i));
            }
        }
        if (old.isEmpty()) {
            return;
        }
        entries.removeAll(old);
        try {
            for (Entry entry : old) {
                Files.deleteIfExists(zplFile(entry.id()));
            }
            save();
        } catch (IOException e) {
            log.warn("Could not clean label history: {}", e.getMessage());
        }
    }

    private void save() throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling("historik.json.ny");
        Files.writeString(temp, json.writeValueAsString(entries));
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    }
}
