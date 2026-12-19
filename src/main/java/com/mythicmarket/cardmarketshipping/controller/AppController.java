package com.mythicmarket.cardmarketshipping.controller;

import com.mythicmarket.cardmarketshipping.app.AppPaths;
import com.mythicmarket.cardmarketshipping.app.AppWindow;
import com.mythicmarket.cardmarketshipping.app.Autostart;
import com.mythicmarket.cardmarketshipping.app.LabelHistory;
import com.mythicmarket.cardmarketshipping.app.LabelHistory.Entry;
import com.mythicmarket.cardmarketshipping.app.LabelHistory.Outcome;
import com.mythicmarket.cardmarketshipping.app.SettingsService;
import com.mythicmarket.cardmarketshipping.app.UpdateService;
import com.mythicmarket.cardmarketshipping.app.UserscriptService;
import com.mythicmarket.cardmarketshipping.service.PrinterService;
import com.mythicmarket.cardmarketshipping.service.SignatureImage;
import com.mythicmarket.cardmarketshipping.service.ZplImage;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.imageio.ImageIO;
import java.awt.Desktop;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Det programmets eget fönster pratar med. */
@RestController
@RequestMapping("/api/app")
@RequiredArgsConstructor
public class AppController {

    private static final int RECENT = 100;

    private final SettingsService settings;
    private final LabelHistory history;
    private final PrinterService printer;
    private final UpdateService updates;
    private final UserscriptService userscript;
    private final Autostart autostart;
    private final SignatureImage signature;

    public record Status(UpdateService.Status update, UserscriptService.Status userscript, List<String> missing,
                         boolean testMode, boolean printerEnabled, boolean printerFound, String printerName,
                         List<Entry> labels) {
    }

    public record SettingsPage(SettingsService.Settings settings, List<String> printers, boolean autostart,
                               boolean autostartSupported, boolean hasSignature) {
    }

    @GetMapping("/ping")
    public String ping() {
        return "cardmarket-shipping";
    }

    @GetMapping("/status")
    public Status status() {
        SettingsService.Settings current = settings.current();
        return new Status(updates.status(), userscript.status(), settings.missing(), current.testMode(),
                current.printerEnabled(), printer.isChosenPrinterInstalled(), current.printerName(), history.recent(RECENT));
    }

    @GetMapping("/settings")
    public SettingsPage settings() {
        return new SettingsPage(settings.current(), printer.installedPrinters(), autostart.isEnabled(),
                autostart.isSupported(), hasSignature());
    }

    @PutMapping("/settings")
    public SettingsPage save(@RequestBody SettingsService.Settings changed) throws IOException {
        settings.save(changed);
        return settings();
    }

    @PutMapping("/autostart")
    public void autostart(@RequestBody Map<String, Boolean> body) throws IOException {
        autostart.set(Boolean.TRUE.equals(body.get("enabled")));
    }

    @PostMapping("/test-print")
    public void testPrint() {
        printer.printTestLabel();
    }

    @PostMapping("/labels/{id}/print")
    public void printAgain(@PathVariable String id) throws IOException {
        Entry entry = find(id);
        byte[] zpl = history.zpl(entry);
        if (zpl == null) {
            throw new IllegalArgumentException("Etiketten finns inte sparad.");
        }
        printer.print(zpl);
        history.update(entry.withOutcome(Outcome.PRINTED, null));
    }

    @PostMapping("/labels/{id}/open-order")
    public void openOrder(@PathVariable String id) throws IOException {
        String orderId = find(id).orderId();
        if (orderId.matches("\\d+")) {
            AppWindow.openInBrowser("https://www.cardmarket.com/en/Magic/Orders/" + orderId);
        } else if (orderId.matches("svm-\\d+")) {
            AppWindow.openInBrowser("https://www.svenskamagic.com/torget/index.php?what=biz&bizid="
                    + orderId.substring("svm-".length()));
        } else {
            throw new IllegalArgumentException("Ordern har inget nummer att öppna.");
        }
    }

    @GetMapping(value = "/signature", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> signature() throws IOException {
        return hasSignature()
                ? ResponseEntity.ok(Files.readAllBytes(signature.file()))
                : ResponseEntity.notFound().build();
    }

    @PutMapping(value = "/signature", consumes = "image/*")
    public void saveSignature(@RequestBody byte[] image) throws IOException {
        Path file = signature.file();
        if (file == null) {
            throw new IllegalStateException("Namnteckningen är avstängd i inställningsfilen.");
        }
        BufferedImage read = ImageIO.read(new ByteArrayInputStream(image));
        if (read == null) {
            throw new IllegalArgumentException("Bilden går inte att läsa. Använd PNG eller JPG.");
        }
        try {
            ZplImage.fromImage(read, 440, 80);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Bilden har inga mörka streck, så inget skulle skrivas ut.");
        }
        ImageIO.write(read, "png", file.toFile());
    }

    @PostMapping("/update/check")
    public Status checkForUpdate() {
        userscript.checkAgain();
        updates.check();
        return status();
    }

    @PostMapping("/update/install")
    public void installUpdate() {
        updates.install();
    }

    @PostMapping("/userscript/open")
    public void openUserscript() throws IOException {
        userscript.openInstallPage();
    }

    @PostMapping("/open-logs")
    public void openLogs() throws IOException {
        Desktop.getDesktop().open(AppPaths.dataDir().resolve("logs").toFile());
    }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class, IOException.class})
    ResponseEntity<Map<String, String>> failed(Exception e) {
        String message = e.getMessage() == null ? e.toString() : e.getMessage();
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(Map.of("message", message));
    }

    private boolean hasSignature() {
        return signature.file() != null && Files.isRegularFile(signature.file());
    }

    private Entry find(String id) {
        return history.find(id).orElseThrow(() ->
                new IllegalArgumentException("Etiketten finns inte kvar i listan."));
    }
}
