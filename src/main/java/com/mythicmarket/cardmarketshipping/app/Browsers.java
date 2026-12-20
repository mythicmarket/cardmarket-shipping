package com.mythicmarket.cardmarketshipping.app;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Webbläsarna som finns installerade. Scroll Rack sparar batcharna i den webbläsare den öppnas i, så en batch
 * måste hamna i den webbläsare användaren faktiskt arbetar i, och det är inte alltid datorns standardwebbläsare.
 */
public final class Browsers {

    private Browsers() {
    }

    public record Browser(String id, String name, Path program) {
    }

    private record Known(String id, String name, String windows, String mac) {
    }

    private static final List<Known> KNOWN = List.of(
            new Known("brave", "Brave", "BraveSoftware/Brave-Browser/Application/brave.exe",
                    "/Applications/Brave Browser.app/Contents/MacOS/Brave Browser"),
            new Known("chrome", "Google Chrome", "Google/Chrome/Application/chrome.exe",
                    "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"),
            new Known("edge", "Microsoft Edge", "Microsoft/Edge/Application/msedge.exe",
                    "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge"),
            new Known("firefox", "Firefox", "Mozilla Firefox/firefox.exe",
                    "/Applications/Firefox.app/Contents/MacOS/firefox"),
            new Known("vivaldi", "Vivaldi", "Vivaldi/Application/vivaldi.exe",
                    "/Applications/Vivaldi.app/Contents/MacOS/Vivaldi"));

    public static List<Browser> installed() {
        List<Path> roots = Stream.of("ProgramFiles", "ProgramFiles(x86)", "LOCALAPPDATA")
                .map(System::getenv).filter(Objects::nonNull).map(Path::of).toList();
        List<Browser> found = new ArrayList<>();
        for (Known known : KNOWN) {
            Stream.concat(roots.stream().map(root -> root.resolve(known.windows())), Stream.of(Path.of(known.mac())))
                    .filter(Files::isRegularFile).findFirst()
                    .ifPresent(program -> found.add(new Browser(known.id(), known.name(), program)));
        }
        return found;
    }

    /** Öppnar adressen i den valda webbläsaren, eller i datorns standardwebbläsare när ingen är vald eller den saknas. */
    public static void open(String url, @Nullable String id) throws IOException {
        Browser chosen = installed().stream().filter(browser -> browser.id().equals(id)).findFirst().orElse(null);
        if (chosen == null) {
            AppWindow.openInBrowser(url);
            return;
        }
        new ProcessBuilder(chosen.program().toString(), url)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
    }
}
