package com.mythicmarket.cardmarketshipping.app;

import com.mythicmarket.cardmarketshipping.app.ElinRow.Zone;
import com.mythicmarket.cardmarketshipping.config.ElinSettings;
import com.mythicmarket.cardmarketshipping.config.PostNordConfig;
import com.mythicmarket.cardmarketshipping.dto.LabelRequest;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Räknar de ospårade breven till fakturaunderlaget i PostNords eLIN. Varje etikett lägger ett brev på rätt rad, och
 * när dagens post är klar blir de en XML-fil som importeras i eLIN. eLIN har inget API, filen är PostNords egen väg in.
 */
@Service
@Slf4j
public class ElinService {

    /** Breven i en skapad fil sparas så länge, för att känna igen en order som skrivs ut igen. */
    static final Duration KEEP = Duration.ofDays(30);

    /**
     * @param included om brevet ska med i nästa fil
     * @param file     filen brevet redan ligger i, null för brev som väntar
     * @param repeats  filen ordern redan låg i när etiketten skrevs ut en gång till, annars null
     */
    public record Letter(String id, String time, String orderId, String recipient, String country, Zone zone,
                         int maxGrams, boolean included, @Nullable String file, @Nullable String repeats) {

        ElinRow row() {
            return new ElinRow(zone, maxGrams);
        }

        Letter with(int newMaxGrams, boolean newIncluded) {
            return new Letter(id, time, orderId, recipient, country, zone, newMaxGrams, newIncluded, file, repeats);
        }

        Letter inFile(@Nullable String newFile) {
            return new Letter(id, time, orderId, recipient, country, zone, maxGrams, included, newFile, repeats);
        }
    }

    public record CreatedFile(String name, String folder, String created, String handInDate, int count) {
    }

    /** Det som sparas i {@code elin.json}. */
    record Saved(List<Letter> letters, @Nullable CreatedFile lastFile) {
    }

    public record RowCount(Zone zone, String title, int maxGrams, int count) {
    }

    /** @param missing uppgifter som måste fyllas i innan en fil kan skapas */
    public record Overview(List<Letter> letters, List<RowCount> rows, int count, int[] limits, String today,
                           List<String> missing, @Nullable CreatedFile lastFile) {
    }

    private final ObjectMapper json;
    private final ElinSettings settings;
    private final PostNordConfig postNord;
    private final Clock clock;
    private final Path store;
    private final Path downloads;
    private final List<Letter> letters = new ArrayList<>();
    private @Nullable CreatedFile lastFile;

    @Autowired
    public ElinService(ObjectMapper json, ElinSettings settings, PostNordConfig postNord) {
        this(json, settings, postNord, Clock.systemDefaultZone(), AppPaths.dataDir(),
                Path.of(System.getProperty("user.home"), "Downloads"));
    }

    ElinService(ObjectMapper json, ElinSettings settings, PostNordConfig postNord, Clock clock, Path dataDir,
                Path downloads) {
        this.json = json;
        this.settings = settings;
        this.postNord = postNord;
        this.clock = clock;
        this.store = dataDir.resolve("elin.json");
        this.downloads = Files.isDirectory(downloads) ? downloads : dataDir.resolve("elin");
        if (Files.isRegularFile(store)) {
            try {
                Saved saved = json.readValue(Files.readString(store), Saved.class);
                letters.addAll(saved.letters());
                lastFile = saved.lastFile();
            } catch (Exception e) {
                // Breven i filen är sådant som ska betalas: lägg undan den i stället för att skriva över den.
                log.error("Could not read elin.json, starting over", e);
                try {
                    Files.move(store, store.resolveSibling("elin.json.trasig"), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException moveFailed) {
                    log.error("Could not keep the damaged elin.json", moveFailed);
                }
            }
        }
    }

    /**
     * Räknar brevet om det ska in i eLIN. Samma order räknas bara en gång: en ny etikett ersätter brevet som väntar,
     * och ligger ordern redan i en fil läggs det nya brevet till utan att vara valt.
     * Ett fel här får aldrig stoppa en etikett som redan är bokad.
     */
    public synchronized void count(LabelRequest request) {
        try {
            PostNordConfig.ServiceEntry service = postNord.resolveService(request.serviceType());
            if (service == null || !service.getCode().equals(settings.getServiceCode())) {
                return;
            }
            int grams = request.letterGrams() != null ? request.letterGrams() : request.weightGrams();
            ElinRow row = ElinRow.of(Zone.of(request.countryName()), grams);
            boolean knownOrder = request.orderId().matches("(svm-)?\\d+");
            String repeats = !knownOrder ? null : letters.stream()
                    .filter(letter -> letter.file() != null && letter.orderId().equals(request.orderId()))
                    .map(Letter::file).findFirst().orElse(null);
            if (knownOrder) {
                letters.removeIf(letter -> letter.file() == null && letter.orderId().equals(request.orderId()));
            }
            letters.addFirst(new Letter(UUID.randomUUID().toString(), Instant.now(clock).toString(), request.orderId(),
                    request.buyerName(), request.countryName(), row.zone(), row.maxGrams(), repeats == null, null,
                    repeats));
            save();
        } catch (Exception e) {
            log.error("Could not count the letter for eLIN, orderId={}", request.orderId(), e);
        }
    }

    public synchronized Overview overview() {
        List<Letter> waiting = waiting();
        List<RowCount> rows = rows(waiting).entrySet().stream()
                .map(row -> new RowCount(row.getKey().zone(), row.getKey().zone().title, row.getKey().maxGrams(),
                        row.getValue()))
                .toList();
        return new Overview(waiting, rows, rows.stream().mapToInt(RowCount::count).sum(), ElinRow.LIMITS,
                LocalDate.now(clock).toString(), missing(), lastFile);
    }

    public synchronized void change(String id, @Nullable Integer maxGrams, @Nullable Boolean included)
            throws IOException {
        Letter letter = find(id);
        int grams = maxGrams == null ? letter.maxGrams() : ElinRow.of(letter.zone(), maxGrams).maxGrams();
        letters.set(letters.indexOf(letter), letter.with(grams, included == null ? letter.included() : included));
        save();
    }

    public synchronized void remove(String id) throws IOException {
        letters.remove(find(id));
        save();
    }

    /** Skapar filen med de valda breven. De ovalda väntar till nästa gång. */
    public synchronized CreatedFile create(LocalDate handInDate) throws IOException {
        if (handInDate.isBefore(LocalDate.now(clock))) {
            throw new IllegalArgumentException("PostNord tar inte emot ett inlämningsdatum som har passerat.");
        }
        List<String> missing = missing();
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Fyll i " + String.join(" och ", missing) + " först.");
        }
        List<Letter> chosen = waiting().stream().filter(Letter::included).toList();
        if (chosen.isEmpty()) {
            throw new IllegalStateException("Inga brev är valda.");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        // eLIN varnar när ett filnamn redan har importerats, så namnet får aldrig återkomma.
        String name = "elin-" + now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss")) + ".xml";
        Files.createDirectories(downloads);
        Files.write(downloads.resolve(name), xml(rows(chosen), handInDate).getBytes(StandardCharsets.UTF_8));

        letters.replaceAll(letter -> chosen.contains(letter) ? letter.inFile(name) : letter);
        Instant limit = Instant.now(clock).minus(KEEP);
        letters.removeIf(letter -> letter.file() != null && Instant.parse(letter.time()).isBefore(limit));
        lastFile = new CreatedFile(name, downloads.toString(), Instant.now(clock).toString(), handInDate.toString(),
                chosen.size());
        save();
        log.info("Created eLIN file {} with {} letters", name, chosen.size());
        return lastFile;
    }

    /** Lägger tillbaka breven ur den senaste filen, när den inte användes. Filen tas bort om den finns kvar. */
    public synchronized void undo() throws IOException {
        if (lastFile == null) {
            throw new IllegalStateException("Det finns ingen fil att ångra.");
        }
        String name = lastFile.name();
        // En order som skrivits ut igen sedan filen gjordes väntar redan, den ska inte bli två brev.
        List<String> waitingAgain = letters.stream().filter(letter -> name.equals(letter.repeats()))
                .map(Letter::orderId).toList();
        letters.removeIf(letter -> name.equals(letter.file()) && waitingAgain.contains(letter.orderId()));
        letters.replaceAll(letter -> {
            if (name.equals(letter.file())) return letter.inFile(null);
            if (!name.equals(letter.repeats())) return letter;
            return new Letter(letter.id(), letter.time(), letter.orderId(), letter.recipient(), letter.country(),
                    letter.zone(), letter.maxGrams(), true, letter.file(), null);
        });
        Files.deleteIfExists(Path.of(lastFile.folder()).resolve(name));
        lastFile = null;
        save();
    }

    /** Filen i Utforskaren, markerad. */
    public void showFile() throws IOException {
        CreatedFile file;
        synchronized (this) {
            file = lastFile;
        }
        Path path = file == null ? null : Path.of(file.folder()).resolve(file.name());
        if (path == null || !Files.isRegularFile(path)) {
            throw new IllegalStateException("Filen finns inte kvar.");
        }
        if (AppPaths.isWindows()) {
            new ProcessBuilder("explorer.exe", "/select,", path.toString()).start();
        } else {
            java.awt.Desktop.getDesktop().open(path.getParent().toFile());
        }
    }

    public void openElin() throws IOException {
        AppWindow.openInBrowser(settings.getUrl());
    }

    private List<Letter> waiting() {
        return letters.stream().filter(letter -> letter.file() == null).toList();
    }

    private Letter find(String id) {
        return waiting().stream().filter(letter -> letter.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Brevet väntar inte längre."));
    }

    private static Map<ElinRow, Integer> rows(List<Letter> letters) {
        return letters.stream().filter(Letter::included)
                .collect(Collectors.toMap(Letter::row, letter -> 1, Integer::sum, TreeMap::new));
    }

    private List<String> missing() {
        List<String> missing = new ArrayList<>();
        if (!customerNumber().matches("\\d{8}")) missing.add("kundnummer (8 siffror)");
        if (!settings.getSsid().matches("\\d{6}")) missing.add("inlämningsställets nummer (6 siffror)");
        if (settings.getContactPerson().isBlank()) missing.add("kontaktperson");
        return missing;
    }

    private String customerNumber() {
        return postNord.getCustomerNumber() == null ? "" : postNord.getCustomerNumber().strip();
    }

    /** Fälten och ordningen följer XSD-schemat under Hjälp i eLIN. Styckvikten är 0, portot följer av artikeln. */
    private String xml(Map<ElinRow, Integer> rows, LocalDate handInDate) {
        StringBuilder xml = new StringBuilder("""
                <?xml version="1.0" encoding="utf-8"?>
                <foljesedlar>
                  <foljesedel>
                    <kundnr>%1$s</kundnr>
                    <inlkundnr>%1$s</inlkundnr>
                    <kontaktperson>%2$s</kontaktperson>
                    <ssid>%3$s</ssid>
                    <inldatum>%4$s</inldatum>
                """.formatted(customerNumber(), escape(settings.getContactPerson().strip()), settings.getSsid(),
                handInDate.format(DateTimeFormatter.BASIC_ISO_DATE)));
        rows.forEach((row, count) -> xml.append("""
                    <foljesedelrad>
                      <artikelkod>%s</artikelkod>
                      <artikelnr>%d</artikelnr>
                      <styckvikt>0</styckvikt>
                      <antal>%d</antal>
                    </foljesedelrad>
                """.formatted(row.zone().articleCode, row.maxGrams(), count)));
        return xml.append("  </foljesedel>\n</foljesedlar>\n").toString();
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void save() throws IOException {
        Files.createDirectories(store.getParent());
        Path temp = store.resolveSibling("elin.json.ny");
        Files.writeString(temp, json.writeValueAsString(new Saved(letters, lastFile)));
        Files.move(temp, store, StandardCopyOption.REPLACE_EXISTING);
    }
}
