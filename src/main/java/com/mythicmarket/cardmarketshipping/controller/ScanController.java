package com.mythicmarket.cardmarketshipping.controller;

import com.mythicmarket.cardmarketshipping.app.ScanService;
import com.mythicmarket.cardmarketshipping.app.ScanService.Handoff;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.Map;

/**
 * Skanningarna: {@code /api/app/scan} är fönstrets egen del, {@code /api/scan/{nyckel}} är det Scroll Rack
 * hämtar batchen från. Nyckeln är slumpad per batch och står bara i adressen som programmet själv öppnar.
 */
@RestController
public class ScanController {

    private final ScanService scans;

    public ScanController(ScanService scans) {
        this.scans = scans;
    }

    /** Det Scroll Rack behöver för att skapa batchen utan att fråga. */
    public record Batch(String name, String condition, boolean foil, String lang, int count) {
    }

    @GetMapping("/api/app/scan")
    public ScanService.Overview overview() throws IOException {
        return scans.overview();
    }

    @PutMapping("/api/app/scan/folder")
    public ScanService.Overview folder(@RequestBody Map<String, String> body) throws IOException {
        scans.setFolder(body.get("folder"));
        return scans.overview();
    }

    @PostMapping("/api/app/scan/send")
    public ScanService.Sent send(@RequestBody ScanService.Request request) throws IOException {
        return scans.send(request);
    }

    @PostMapping("/api/app/scan/open")
    public void openAgain() throws IOException {
        scans.openAgain();
    }

    @GetMapping("/api/app/scan/image/{index}")
    public ResponseEntity<Resource> image(@PathVariable int index) throws IOException {
        Resource image = new FileSystemResource(scans.image(index));
        return ResponseEntity.ok()
                .contentType(MediaTypeFactory.getMediaType(image).orElse(MediaType.APPLICATION_OCTET_STREAM))
                .cacheControl(CacheControl.noStore())
                .header("Cross-Origin-Resource-Policy", "same-origin") // andra sidor ska inte kunna visa skanningarna
                .body(image);
    }

    @GetMapping("/api/scan/{token}")
    public Batch batch(@PathVariable String token) {
        Handoff handoff = find(token);
        return new Batch(handoff.name(), handoff.condition(), handoff.foil(), handoff.lang(), handoff.count());
    }

    @GetMapping("/api/scan/{token}/zip")
    public ResponseEntity<Resource> zip(@PathVariable String token) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .cacheControl(CacheControl.noStore())
                .body(new FileSystemResource(find(token).zip()));
    }

    /** Scroll Rack har sparat batchen. Att kvittera två gånger gör ingenting. */
    @PostMapping("/api/scan/{token}/done")
    public void done(@PathVariable String token) {
        scans.done(token);
    }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class, IOException.class})
    ResponseEntity<Map<String, String>> failed(Exception e) {
        String message = e.getMessage() == null ? e.toString() : e.getMessage();
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(Map.of("message", message));
    }

    private Handoff find(String token) {
        Handoff handoff = scans.handoff(token);
        if (handoff == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Batchen är redan hämtad eller finns inte.");
        }
        return handoff;
    }
}
