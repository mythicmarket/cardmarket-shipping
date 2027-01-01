package com.mythicmarket.cardmarketshipping.controller;

import com.mythicmarket.cardmarketshipping.app.ElinService;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.LocalDate;
import java.util.Map;

/** Fliken eLIN i programmets fönster. */
@RestController
@RequestMapping("/api/app/elin")
@RequiredArgsConstructor
public class ElinController {

    private final ElinService elin;

    public record Change(@Nullable Integer maxGrams, @Nullable Boolean included) {
    }

    public record Create(LocalDate handInDate) {
    }

    @GetMapping
    public ElinService.Overview overview() {
        return elin.overview();
    }

    @PutMapping("/letters/{id}")
    public ElinService.Overview change(@PathVariable String id, @RequestBody Change change) throws IOException {
        elin.change(id, change.maxGrams(), change.included());
        return elin.overview();
    }

    @DeleteMapping("/letters/{id}")
    public ElinService.Overview remove(@PathVariable String id) throws IOException {
        elin.remove(id);
        return elin.overview();
    }

    @PostMapping("/create")
    public ElinService.CreatedFile create(@RequestBody Create create) throws IOException {
        return elin.create(create.handInDate());
    }

    @PostMapping("/undo")
    public ElinService.Overview undo() throws IOException {
        elin.undo();
        return elin.overview();
    }

    @PostMapping("/show-file")
    public void showFile() throws IOException {
        elin.showFile();
    }

    @PostMapping("/open")
    public void open() throws IOException {
        elin.openElin();
    }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class, IOException.class})
    ResponseEntity<Map<String, String>> failed(Exception e) {
        String message = e.getMessage() == null ? e.toString() : e.getMessage();
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(Map.of("message", message));
    }
}
