package com.mythicmarket.cardmarketshipping.app;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Start tillsammans med Windows, via användarens Run-nyckel. Slås på första gången, sedan bestämmer användaren. */
@Service
@RequiredArgsConstructor
@Slf4j
public class Autostart {

    private static final String KEY = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run";
    private static final String NAME = "CardmarketShipping";
    private static final String DECIDED = "AUTOSTART_VALD";

    private final AppState state;
    private volatile boolean enabled;

    @EventListener(ApplicationReadyEvent.class)
    void firstRun() {
        if (!isSupported()) {
            return;
        }
        try {
            if (state.get(DECIDED) == null) {
                set(true);
            } else {
                enabled = reg("query", KEY, "/v", NAME) == 0;
            }
        } catch (IOException e) {
            log.warn("Could not set autostart: {}", e.getMessage());
        }
    }

    public boolean isSupported() {
        return AppPaths.isWindows() && AppPaths.executable() != null;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void set(boolean on) throws IOException {
        Path exe = AppPaths.executable();
        if (!isSupported() || exe == null) {
            throw new IllegalStateException("Autostart fungerar bara i det installerade programmet.");
        }
        int result = on
                ? reg("add", KEY, "/v", NAME, "/t", "REG_SZ", "/f", "/d",
                        "\\\"" + exe + "\\\" " + Launcher.BACKGROUND)
                : reg("delete", KEY, "/v", NAME, "/f");
        if (on && result != 0) {
            throw new IOException("Windows tog inte emot ändringen (kod " + result + ").");
        }
        enabled = on;
        state.set(DECIDED, "ja");
    }

    private static int reg(String... arguments) throws IOException {
        List<String> command = new ArrayList<>(List.of("reg.exe"));
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        try {
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroy();
                throw new IOException("reg.exe svarar inte");
            }
            return process.exitValue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }
}
