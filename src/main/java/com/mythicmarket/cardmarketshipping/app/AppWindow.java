package com.mythicmarket.cardmarketshipping.app;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.Desktop;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Programfönstret: Edge (eller Chrome) i appläge, alltså utan flikar och adressfält, med egen profil.
 * Finns ingen av dem öppnas sidan i den vanliga webbläsaren.
 */
public final class AppWindow {

    /** Samma som sidans titel, så att ett öppet fönster går att hitta. */
    static final String TITLE = "Cardmarket Shipping";
    private static final Logger log = LoggerFactory.getLogger(AppWindow.class);

    private AppWindow() {
    }

    public static void open(int port) {
        if (AppPaths.isWindows() && bringToFront()) {
            return;
        }
        String url = "http://localhost:" + port + "/";
        try {
            Path browser = findBrowser();
            if (browser == null) {
                openInBrowser(url);
                return;
            }
            new ProcessBuilder(browser.toString(), "--app=" + url,
                    "--user-data-dir=" + AppPaths.dataDir().resolve("fonster"),
                    "--window-size=1080,760", "--no-first-run", "--no-default-browser-check", "--disable-sync",
                    "--disable-features=Translate")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
        } catch (IOException e) {
            log.warn("Could not open the window", e);
        }
    }

    /** Användarens vanliga webbläsare, där Tampermonkey och inloggningen på Cardmarket finns. */
    public static void openInBrowser(String url) throws IOException {
        Desktop.getDesktop().browse(URI.create(url));
    }

    private static @Nullable Path findBrowser() {
        Stream<Path> windows = Stream.of(
                        "Microsoft/Edge/Application/msedge.exe", "Google/Chrome/Application/chrome.exe")
                .flatMap(exe -> Stream.of("ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA")
                        .map(System::getenv).filter(Objects::nonNull).map(root -> Path.of(root, exe)));
        Stream<Path> mac = Stream.of(
                Path.of("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"),
                Path.of("/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge"));
        return Stream.concat(windows, mac).filter(Files::isRegularFile).findFirst().orElse(null);
    }

    /** Lyfter fram fönstret om det redan är öppet, istället för att öppna ett till. */
    private static boolean bringToFront() {
        try (Arena arena = Arena.ofConfined()) {
            Linker linker = Linker.nativeLinker();
            SymbolLookup user32 = SymbolLookup.libraryLookup("user32", arena);
            MethodHandle find = linker.downcallHandle(user32.findOrThrow("FindWindowW"),
                    FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            MethodHandle isMinimized = linker.downcallHandle(user32.findOrThrow("IsIconic"),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            MethodHandle show = linker.downcallHandle(user32.findOrThrow("ShowWindow"),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
            MethodHandle toForeground = linker.downcallHandle(user32.findOrThrow("SetForegroundWindow"),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));

            MemorySegment window = (MemorySegment) find.invokeExact(
                    arena.allocateFrom("Chrome_WidgetWin_1", StandardCharsets.UTF_16LE),
                    arena.allocateFrom(TITLE, StandardCharsets.UTF_16LE));
            if (window.address() == 0) {
                return false;
            }
            if ((int) isMinimized.invokeExact(window) != 0) {
                int restore = 9;
                int _ = (int) show.invokeExact(window, restore);
            }
            int _ = (int) toForeground.invokeExact(window);
            return true;
        } catch (Throwable e) {
            log.debug("Could not look for an open window", e);
            return false;
        }
    }
}
