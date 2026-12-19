package com.mythicmarket.cardmarketshipping.app;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Letar efter nya versioner på GitHub och installerar dem när användaren trycker på knappen.
 * Installationsfilen kontrolleras mot GitHubs SHA-256 innan den körs. Själva bytet görs av Windows
 * installationsprogram medan programmet är stängt, och går det fel ligger den gamla versionen kvar.
 */
@Service
@Slf4j
public class UpdateService {

    static final String INSTALLER_SUFFIX = ".msi";
    private static final String PREVIOUS_ATTEMPT = "UPPDATERING_TILL";

    public enum Phase { IDLE, CHECKING, DOWNLOADING, INSTALLING }

    /**
     * @param available nyare version som finns att hämta, annars null
     * @param notes     vad som ändrats, texten från releasen
     */
    public record Status(String currentVersion, Phase phase, @Nullable String available, @Nullable String notes,
                         int percent, @Nullable String lastChecked, @Nullable String error, boolean canInstall) {
    }

    public record UpdateAvailable(String version) {
    }

    record Installer(String version, String notes, String url, String sha256, long size) {
    }

    private final RestClient restClient;
    private final AppState state;
    private final ApplicationEventPublisher events;
    private final AppExit appExit;
    private final String releaseUrl;
    private final boolean checkEnabled;
    private final String currentVersion;
    private final Path folder = AppPaths.dataDir().resolve("uppdatering");
    private final ScheduledExecutorService schedule = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("update-check").factory());

    private volatile Phase phase = Phase.IDLE;
    private volatile @Nullable Installer installer;
    private volatile @Nullable String lastChecked;
    private volatile @Nullable String error;
    private volatile int percent;

    public UpdateService(RestClient restClient, AppState state, ApplicationEventPublisher events, AppExit appExit,
                         ObjectProvider<BuildProperties> buildProperties,
                         @Value("${app.release-url}") String releaseUrl,
                         @Value("${app.update-check-enabled:true}") boolean checkEnabled) {
        this.restClient = restClient;
        this.state = state;
        this.events = events;
        this.appExit = appExit;
        this.releaseUrl = releaseUrl;
        this.checkEnabled = checkEnabled;
        // Finns bara i en byggd jar, inte när koden körs direkt.
        BuildProperties build = buildProperties.getIfAvailable();
        this.currentVersion = build == null ? "0-utveckling" : build.getVersion();
    }

    public Status status() {
        Installer found = installer;
        return new Status(currentVersion, phase, found == null ? null : found.version(),
                found == null ? null : found.notes(), percent, lastChecked, error, canInstall());
    }

    @PostConstruct
    void reportPreviousAttempt() {
        String attempted = state.get(PREVIOUS_ATTEMPT);
        if (attempted == null || attempted.isEmpty()) {
            return;
        }
        state.set(PREVIOUS_ATTEMPT, "");
        if (Versions.isNewer(attempted, currentVersion)) {
            error = "Version " + attempted + " installerades inte, du kör fortfarande " + currentVersion
                    + ". Försök igen.";
            log.warn("Update to {} did not happen, see {}", attempted, folder.resolve("installation.log"));
        } else {
            log.info("Updated to {}", currentVersion);
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    void startChecking() {
        if (checkEnabled) {
            schedule.scheduleWithFixedDelay(this::checkQuietly, 3, 4 * 60 * 60, TimeUnit.SECONDS);
        }
    }

    @PreDestroy
    void stop() {
        schedule.shutdownNow();
    }

    /** Den automatiska kontrollen: utan nät är inget att störa med, nästa försök kommer av sig självt. */
    private void checkQuietly() {
        String before = error;
        check();
        error = before;
    }

    public synchronized void check() {
        if (phase != Phase.IDLE) {
            return;
        }
        phase = Phase.CHECKING;
        error = null;
        try {
            Installer previous = installer;
            Map<String, Object> release = restClient.get().uri(releaseUrl)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "cardmarket-shipping-updater")
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {
                    });
            Installer found = findInstaller(release, currentVersion);
            installer = found;
            lastChecked = Instant.now().toString();
            if (found != null && (previous == null || !previous.version().equals(found.version()))) {
                log.info("Version {} is available", found.version());
                events.publishEvent(new UpdateAvailable(found.version()));
            }
        } catch (Exception e) {
            log.warn("Update check failed: {}", e.getMessage());
            error = "Det gick inte att kolla efter uppdateringar. Är datorn uppkopplad?";
        } finally {
            phase = Phase.IDLE;
        }
    }

    /** Installationsfilen i releasen om den är nyare, annars null. */
    static @Nullable Installer findInstaller(@Nullable Map<String, Object> release, String currentVersion) {
        if (release == null || !(release.get("tag_name") instanceof String tag)) {
            return null;
        }
        String version = tag.startsWith("v") ? tag.substring(1) : tag;
        if (!Versions.isNewer(version, currentVersion) || !(release.get("assets") instanceof List<?> assets)) {
            return null;
        }
        for (Object item : assets) {
            if (item instanceof Map<?, ?> asset
                    && asset.get("name") instanceof String name && name.endsWith(INSTALLER_SUFFIX)
                    && asset.get("browser_download_url") instanceof String url
                    && asset.get("digest") instanceof String digest && digest.startsWith("sha256:")) {
                long size = asset.get("size") instanceof Number number ? number.longValue() : 0;
                return new Installer(version, release.get("body") instanceof String body ? body : "",
                        url, digest.substring("sha256:".length()), size);
            }
        }
        return null;
    }

    private boolean canInstall() {
        return AppPaths.isWindows() && AppPaths.executable() != null;
    }

    /** Startar hämtning och installation i bakgrunden. Gränssnittet följer läget via {@link #status()}. */
    public synchronized void install() {
        Installer target = installer;
        if (target == null || phase != Phase.IDLE || !canInstall()) {
            return;
        }
        phase = Phase.DOWNLOADING;
        percent = 0;
        error = null;
        Thread.ofPlatform().name("update-install").start(() -> {
            try {
                Path file = download(target);
                phase = Phase.INSTALLING;
                state.set(PREVIOUS_ATTEMPT, target.version());
                startInstaller(file);
                // Gränssnittet hinner läsa "installerar" innan servern försvinner.
                Thread.sleep(1500);
                log.info("Closing to install {}", target.version());
            } catch (Exception e) {
                log.error("Update to {} failed", target.version(), e);
                state.set(PREVIOUS_ATTEMPT, "");
                error = "Uppdateringen gick inte igenom: " + e.getMessage();
                phase = Phase.IDLE;
                return;
            }
            appExit.exit();
        });
    }

    private Path download(Installer target) throws Exception {
        Files.createDirectories(folder);
        Path file = folder.resolve("CardmarketShipping-" + target.version() + INSTALLER_SUFFIX);
        URLConnection connection = URI.create(target.url()).toURL().openConnection();
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(60_000);
        MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new DigestInputStream(connection.getInputStream(), sha256);
             OutputStream out = Files.newOutputStream(file)) {
            byte[] buffer = new byte[1 << 16];
            long done = 0;
            for (int read; (read = in.read(buffer)) > 0; ) {
                out.write(buffer, 0, read);
                done += read;
                percent = target.size() > 0 ? (int) Math.min(100, done * 100 / target.size()) : 0;
            }
        }
        if (!HexFormat.of().formatHex(sha256.digest()).equalsIgnoreCase(target.sha256())) {
            Files.deleteIfExists(file);
            throw new IOException("filen stämmer inte med den som släpptes, den har kastats.");
        }
        return file;
    }

    /**
     * Ett litet skript som väntar tills programmet stängts, kör Windows installationsprogram och startar
     * programmet igen. Startar det även om installationen misslyckas, då är det den gamla versionen som kör.
     */
    private void startInstaller(Path msi) throws IOException {
        Path exe = AppPaths.executable();
        if (exe == null) {
            throw new IllegalStateException("programmet är inte installerat");
        }
        Path script = folder.resolve("installera.cmd");
        Files.writeString(script, installScript(msi, exe, folder.resolve("installation.log")));
        new ProcessBuilder("cmd.exe", "/d", "/c", script.toString())
                .directory(folder.toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
    }

    static String installScript(Path msi, Path exe, Path logFile) {
        // ping istället för timeout: timeout vägrar köra utan tangentbord.
        return String.join("\r\n",
                "@echo off",
                "chcp 65001 >nul",
                "set /a TRIES=0",
                ":wait",
                "ping -n 2 127.0.0.1 >nul",
                "set /a TRIES+=1",
                "tasklist /fi \"IMAGENAME eq " + exe.getFileName() + "\" | find /i \"" + exe.getFileName() + "\" >nul",
                "if not errorlevel 1 if %TRIES% lss 20 goto wait",
                "taskkill /f /im \"" + exe.getFileName() + "\" >nul 2>&1",
                "msiexec /i \"" + msi + "\" /passive /norestart /l*v \"" + logFile + "\"",
                "start \"\" \"" + exe + "\" " + Launcher.BACKGROUND,
                "del \"" + msi + "\"",
                "");
    }
}
