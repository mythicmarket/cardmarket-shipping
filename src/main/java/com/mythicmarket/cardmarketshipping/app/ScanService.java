package com.mythicmarket.cardmarketshipping.app;

import com.mythicmarket.cardmarketshipping.app.ScanFolder.Image;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Skanningarna på väg till Scroll Rack. Programmet hittar bilderna skannerprogrammet sparat, packar dem som en
 * batch med namn och skick och lämnar ut den till Scroll Rack i webbläsaren. När Scroll Rack kvitterat att batchen
 * är sparad flyttas bilderna till arkivet, så att mappen är tom inför nästa skanning.
 */
@Service
public class ScanService {

    public static final Set<String> CONDITIONS = Set.of("MT", "NM", "EX", "GD", "LP", "PL", "PO");

    private static final Logger log = LoggerFactory.getLogger(ScanService.class);
    private static final String FOLDER = "scan.folder";
    private static final String LAST_SERIES = "scan.series";
    private static final String SENT_SERIES = "scan.sent-series";
    private static final String CONDITION = "scan.condition";
    private static final String FOIL = "scan.foil";
    private static final String LANG = "scan.lang";
    private static final String BROWSER = "scan.browser";
    private static final String LAST_NAME = "scan.last-name";
    private static final String LAST_COUNT = "scan.last-count";
    private static final String LAST_TIME = "scan.last-time";
    private static final int REMEMBERED_SERIES = 80;
    /** Så länge väntar vi efter den senast sparade bilden innan batchen räknas som färdigsparad. */
    private static final Duration SETTLED = Duration.ofSeconds(3);

    private final AppState state;
    private final Path zipFolder;
    private final String scrollRackUrl;
    private final boolean desktop;
    private final int port;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final ScheduledExecutorService watcher = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("scan-watch").factory());

    private @Nullable Handoff waiting;
    private @Nullable String seen;
    private @Nullable Instant seenNewest;
    private @Nullable String fresh;
    private @Nullable String archiveError;

    @Autowired
    public ScanService(AppState state, @Value("${app.scroll-rack-url}") String scrollRackUrl,
                       @Value("${app.desktop:false}") boolean desktop, @Value("${server.port:8081}") int port) {
        this(state, AppPaths.dataDir().resolve("skanningar"), scrollRackUrl, desktop, port, Clock.systemUTC());
    }

    ScanService(AppState state, Path zipFolder, String scrollRackUrl, boolean desktop, int port, Clock clock) {
        this.state = state;
        this.zipFolder = zipFolder;
        this.scrollRackUrl = scrollRackUrl.replaceAll("/+$", "");
        this.desktop = desktop;
        this.port = port;
        this.clock = clock;
        deleteOldZips();
    }

    /**
     * Det användaren väljer i fönstret.
     *
     * @param browser webbläsaren Scroll Rack ska öppnas i (se {@link Browsers}), tom för datorns standardwebbläsare
     */
    public record Request(String series, String condition, boolean foil, String lang, @Nullable String browser) {
    }

    public record BrowserChoice(String id, String name) {
    }

    /** En packad batch som Scroll Rack ska hämta. Finns bara i minnet: efter en omstart skickas batchen om. */
    public record Handoff(String token, String name, String series, String condition, boolean foil, String lang,
                          int count, Path zip, Path folder, List<Path> files, Instant sent) {
    }

    /** @param url adressen som öppnats i webbläsaren */
    public record Sent(String name, int count, String url) {
    }

    public record Waiting(String name, int count, Instant sent) {
    }

    public record LastSent(String name, int count, Instant time) {
    }

    /**
     * Läget i skanningsmappen, för fönstret.
     *
     * @param fingerprint ändras när bilderna i mappen ändras
     * @param fresh       en ny batch har sparats sedan programmet startade och är inte skickad
     * @param waiting     batchen är skickad men Scroll Rack har inte kvitterat den
     * @param browser     webbläsaren Scroll Rack öppnas i, tom för datorns standardwebbläsare
     */
    public record Overview(String folder, boolean folderFound, int count, @Nullable String first, @Nullable String last,
                           @Nullable Instant saved, List<String> prefixes, String suggestion, String condition,
                           boolean foil, String lang, String fingerprint, boolean fresh, @Nullable Waiting waiting,
                           @Nullable LastSent lastSent, @Nullable String archiveError, String browser,
                           List<BrowserChoice> browsers) {
    }

    public synchronized Overview overview() throws IOException {
        Path folder = folder();
        List<Image> images = ScanFolder.images(folder);
        String fingerprint = fingerprint(folder, images);
        Handoff handoff = waiting;
        return new Overview(folder == null ? "" : folder.toString(), folder != null && Files.isDirectory(folder),
                images.size(), images.isEmpty() ? null : images.getFirst().name(),
                images.isEmpty() ? null : images.getLast().name(), newest(images), ScanFolder.prefixes(images),
                suggestion(images), remembered(CONDITION, "NM"), Boolean.parseBoolean(state.get(FOIL)),
                remembered(LANG, "EN"), fingerprint, fingerprint.equals(fresh),
                handoff == null ? null : new Waiting(handoff.name(), handoff.count(), handoff.sent()),
                lastSent(), archiveError, remembered(BROWSER, ""),
                Browsers.installed().stream().map(browser -> new BrowserChoice(browser.id(), browser.name())).toList());
    }

    /** Byter mapp. Tom text går tillbaka till mappen ScanSmart sparar i. */
    public synchronized void setFolder(@Nullable String text) {
        String chosen = text == null ? "" : text.strip().replaceAll("^\"|\"$", "");
        if (!chosen.isEmpty()) {
            Path folder;
            try {
                folder = Path.of(chosen);
            } catch (InvalidPathException e) {
                throw new IllegalArgumentException("Det där är ingen sökväg till en mapp.");
            }
            if (!Files.isDirectory(folder)) {
                throw new IllegalArgumentException("Mappen finns inte: " + chosen);
            }
        }
        state.set(FOLDER, chosen);
        seen = null;
        fresh = null;
    }

    /** Packar bilderna i mappen som en batch och öppnar Scroll Rack, som hämtar den. */
    public synchronized Sent send(Request request) throws IOException {
        String series = request.series() == null ? "" : request.series().strip();
        if (!ScanFolder.SERIES.matcher(series).matches()) {
            throw new IllegalArgumentException(
                    "Serien får bara ha bokstäver, siffror och bindestreck, högst 12 tecken. Till exempel QQ3.");
        }
        if (!CONDITIONS.contains(request.condition())) {
            throw new IllegalArgumentException("Välj ett skick.");
        }
        String lang = request.lang() == null ? "" : request.lang();
        if (!lang.matches("[A-Z]{2,3}")) {
            throw new IllegalArgumentException("Välj ett språk.");
        }
        Path folder = folder();
        List<Image> images = ScanFolder.images(folder);
        if (folder == null || images.isEmpty()) {
            throw new IllegalArgumentException("Det finns inga bilder att skicka i skanningsmappen.");
        }
        forget(waiting);
        byte[] secret = new byte[16];
        random.nextBytes(secret);
        String token = HexFormat.of().formatHex(secret);
        Path zip = zipFolder.resolve(token + ".zip");
        ScanFolder.zip(images, series, zip);
        Handoff handoff = new Handoff(token, ScanFolder.batchName(series, images.size()), series, request.condition(),
                request.foil(), lang, images.size(), zip, folder, images.stream().map(Image::file).toList(),
                clock.instant());
        waiting = handoff;
        fresh = null;
        archiveError = null;
        state.set(CONDITION, request.condition());
        state.set(FOIL, Boolean.toString(request.foil()));
        state.set(LANG, lang);
        state.set(BROWSER, request.browser() == null ? "" : request.browser().strip());

        String url = url(handoff);
        openInBrowser(url);
        log.info("Packed {} with {} images for Scroll Rack", handoff.name(), handoff.count());
        return new Sent(handoff.name(), handoff.count(), url);
    }

    /** Öppnar Scroll Rack igen för en batch som inte hämtats, t.ex. när fliken stängdes för tidigt. */
    public synchronized void openAgain() throws IOException {
        Handoff handoff = waiting;
        if (handoff == null) {
            throw new IllegalArgumentException("Det finns ingen batch som väntar på Scroll Rack.");
        }
        openInBrowser(url(handoff));
    }

    /** Batchen Scroll Rack frågar efter, eller null när den redan är hämtad eller aldrig fanns. */
    public synchronized @Nullable Handoff handoff(String token) {
        Handoff handoff = waiting;
        return handoff != null && handoff.token().equals(token) ? handoff : null;
    }

    /**
     * Scroll Rack har sparat batchen: bilderna flyttas till arkivet och serien räknas som använd.
     * Svarar false när batchen redan är kvitterad eller aldrig fanns.
     */
    public synchronized boolean done(String token) {
        Handoff handoff = handoff(token);
        if (handoff == null) {
            return false;
        }
        waiting = null;
        deleteQuietly(handoff.zip());
        state.set(LAST_SERIES, handoff.series());
        List<String> sent = new ArrayList<>(sentSeries());
        sent.remove(handoff.series());
        sent.addFirst(handoff.series());
        state.set(SENT_SERIES, String.join(",", sent.subList(0, Math.min(sent.size(), REMEMBERED_SERIES))));
        state.set(LAST_NAME, handoff.name());
        state.set(LAST_COUNT, Integer.toString(handoff.count()));
        state.set(LAST_TIME, clock.instant().toString());
        try {
            Path archive = ScanFolder.archive(handoff.folder(), handoff.files(), handoff.series(), handoff.name());
            log.info("Scroll Rack has {}. Moved the images to {}", handoff.name(), archive);
        } catch (IOException | RuntimeException e) {
            log.warn("Could not move the images of {} to the archive", handoff.name(), e);
            archiveError = "Bilderna till " + handoff.name() + " ligger i Scroll Rack men gick inte att flytta till "
                    + ScanFolder.ARCHIVE + ". Flytta eller ta bort dem själv innan nästa skanning.";
        }
        seen = null; // mappen ändrades av oss, det är ingen ny batch
        return true;
    }

    /** Bilden på en viss plats i mappen, för förhandsvisningen i fönstret. */
    public synchronized Path image(int index) throws IOException {
        List<Image> images = ScanFolder.images(folder());
        if (index < 0 || index >= images.size()) {
            throw new IllegalArgumentException("Bilden finns inte kvar i mappen.");
        }
        return images.get(index).file();
    }

    @EventListener(ApplicationReadyEvent.class)
    void watch() {
        watcher.scheduleWithFixedDelay(() -> {
            try {
                if (look() && desktop) {
                    AppWindow.open(port);
                }
            } catch (Exception e) {
                log.debug("Could not look in the scan folder", e);
            }
        }, 2, 2, TimeUnit.SECONDS);
    }

    /**
     * Tittar i mappen. Svarar true en gång när en ny batch är färdigsparad: bilder som inte fanns vid förra
     * titten, och ingen bild sparad de senaste sekunderna. Det som låg i mappen när programmet startade räknas inte.
     */
    synchronized boolean look() throws IOException {
        Path folder = folder();
        List<Image> images = ScanFolder.images(folder);
        String fingerprint = fingerprint(folder, images);
        Instant newest = newest(images);
        if (seen == null) {
            seen = fingerprint;
            seenNewest = newest;
            return false;
        }
        if (fingerprint.equals(seen)) {
            return false;
        }
        if (newest != null && newest.isAfter(clock.instant().minus(SETTLED))) {
            return false; // sparas fortfarande
        }
        boolean added = newest != null && (seenNewest == null || newest.isAfter(seenNewest));
        seen = fingerprint;
        seenNewest = newest;
        if (!added) {
            return false;
        }
        fresh = fingerprint;
        return true;
    }

    private @Nullable Path folder() {
        String chosen = state.get(FOLDER);
        try {
            return chosen == null || chosen.isBlank() ? ScanFolder.scanSmartFolder() : Path.of(chosen);
        } catch (InvalidPathException e) {
            return null;
        }
    }

    /**
     * Serien som föreslås. Har bilderna sparats under ett serienamn som inte är skickat förut gäller det,
     * annars nästa efter den senast skickade. Så går det både att namnge i skannerprogrammet och att strunta i det.
     */
    private String suggestion(List<Image> images) {
        List<String> prefixes = ScanFolder.prefixes(images);
        if (prefixes.size() == 1) {
            String prefix = prefixes.getFirst();
            boolean looksLikeSeries = prefix.length() <= 8 && prefix.chars().anyMatch(Character::isDigit)
                    && ScanFolder.SERIES.matcher(prefix).matches();
            if (looksLikeSeries && !sentSeries().contains(prefix)) {
                return prefix;
            }
        }
        return ScanFolder.nextSeries(state.get(LAST_SERIES));
    }

    private List<String> sentSeries() {
        String sent = state.get(SENT_SERIES);
        return sent == null || sent.isBlank() ? List.of() : Arrays.asList(sent.split(","));
    }

    private @Nullable LastSent lastSent() {
        try {
            String name = state.get(LAST_NAME);
            return name == null ? null
                    : new LastSent(name, Integer.parseInt(state.get(LAST_COUNT)), Instant.parse(state.get(LAST_TIME)));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String remembered(String name, String otherwise) {
        String value = state.get(name);
        return value == null || value.isBlank() ? otherwise : value;
    }

    private String url(Handoff handoff) {
        return scrollRackUrl + "/#/hamta?t=" + handoff.token() + "&p=" + port;
    }

    private void openInBrowser(String url) throws IOException {
        if (desktop) {
            Browsers.open(url, state.get(BROWSER));
        }
    }

    private void forget(@Nullable Handoff handoff) {
        if (handoff != null) {
            deleteQuietly(handoff.zip());
        }
    }

    private void deleteOldZips() {
        if (!Files.isDirectory(zipFolder)) {
            return;
        }
        try (Stream<Path> files = Files.list(zipFolder)) {
            files.filter(file -> file.getFileName().toString().endsWith(".zip")).forEach(ScanService::deleteQuietly);
        } catch (IOException e) {
            log.debug("Could not clean up old zip files", e);
        }
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.debug("Could not delete {}", file, e);
        }
    }

    private static @Nullable Instant newest(List<Image> images) {
        return images.stream().map(Image::saved).max(Instant::compareTo).orElse(null);
    }

    private static String fingerprint(@Nullable Path folder, List<Image> images) {
        Instant newest = newest(images);
        return folder + "|" + images.size() + "|" + (newest == null ? 0 : newest.toEpochMilli())
                + "|" + (images.isEmpty() ? "" : images.getLast().name());
    }
}
