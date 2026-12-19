package com.mythicmarket.cardmarketshipping.app;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;

/**
 * Håller koll på knappen på Cardmarket. Userscriptet ligger i Tampermonkey och kan inte uppdateras härifrån,
 * men programmet kan säga till när det är gammalt och öppna installationssidan.
 */
@Service
@Slf4j
public class UserscriptService {

    private static final String INSTALLED = "USERSCRIPT_VERSION";
    private static final Duration CHECK_EVERY = Duration.ofMinutes(30);

    /** @param installed null tills en ordersida öppnats med version 1.17 eller senare */
    public record Status(@Nullable String installed, @Nullable String latest, boolean outdated) {
    }

    private final RestClient restClient;
    private final AppState state;
    private final String url;
    private final boolean checkEnabled;
    private volatile @Nullable String installed;
    private volatile @Nullable String latest;
    private volatile Instant checkedAt = Instant.EPOCH;

    public UserscriptService(RestClient restClient, AppState state,
                             @Value("${app.userscript-url}") String url,
                             @Value("${app.update-check-enabled:true}") boolean checkEnabled) {
        this.restClient = restClient;
        this.state = state;
        this.url = url;
        this.checkEnabled = checkEnabled;
        this.installed = state.get(INSTALLED);
    }

    public void seen(@Nullable String version) {
        if (version == null || !version.matches("[\\d.]{1,20}") || version.equals(installed)) {
            return;
        }
        installed = version;
        state.set(INSTALLED, version);
    }

    public Status status() {
        refreshInBackground();
        String have = installed;
        String newest = latest;
        return new Status(have, newest, have != null && newest != null && Versions.isNewer(newest, have));
    }

    public void openInstallPage() throws IOException {
        AppWindow.openInBrowser(url);
    }

    /** Glömmer senaste svaret, så att nästa statusfråga hämtar ett nytt. */
    public void checkAgain() {
        checkedAt = Instant.EPOCH;
    }

    private void refreshInBackground() {
        synchronized (this) {
            if (!checkEnabled || checkedAt.plus(CHECK_EVERY).isAfter(Instant.now())) {
                return;
            }
            checkedAt = Instant.now();
        }
        Thread.ofVirtual().start(() -> {
            try {
                String source = restClient.get().uri(url).retrieve().body(String.class);
                String version = source == null ? null : Versions.ofUserscript(source);
                if (version != null) {
                    latest = version;
                }
            } catch (Exception e) {
                log.warn("Could not check the userscript version: {}", e.getMessage());
            }
        });
    }
}
