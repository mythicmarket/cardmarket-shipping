package com.mythicmarket.cardmarketshipping.controller;

import com.mythicmarket.cardmarketshipping.app.ElinService;
import com.mythicmarket.cardmarketshipping.app.LabelHistory;
import com.mythicmarket.cardmarketshipping.app.LabelHistory.Outcome;
import com.mythicmarket.cardmarketshipping.app.SettingsService;
import com.mythicmarket.cardmarketshipping.app.UserscriptService;
import com.mythicmarket.cardmarketshipping.config.PostNordConfig;
import com.mythicmarket.cardmarketshipping.config.PrinterConfig;
import com.mythicmarket.cardmarketshipping.dto.GeneratedLabel;
import com.mythicmarket.cardmarketshipping.dto.LabelRequest;
import com.mythicmarket.cardmarketshipping.service.PostNordService;
import com.mythicmarket.cardmarketshipping.service.PrinterService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Det userscriptet pratar med. */
@Slf4j
@RestController
@RequestMapping("/api/labels")
@RequiredArgsConstructor
public class LabelController {

    /** Response header carrying the shipment's tracking number, when PostNord gave one. */
    public static final String TRACKING_HEADER = "X-Tracking-Number";
    /** Request header where the userscript (1.17 and later) tells its own version. */
    public static final String USERSCRIPT_HEADER = "X-Userscript-Version";

    private final PostNordService postNordService;
    private final PostNordConfig postNordConfig;
    private final PrinterConfig printerConfig;
    private final PrinterService printerService;
    private final LabelHistory history;
    private final ElinService elin;
    private final SettingsService settings;
    private final UserscriptService userscript;

    /** Skickas när en ordersida öppnas, så att programmet vet vilken version av userscriptet som är installerad. */
    @PostMapping("/hello")
    public ResponseEntity<Void> hello(@RequestHeader(name = USERSCRIPT_HEADER, required = false) String version) {
        userscript.seen(version);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(value = "/generate", produces = "application/zpl")
    public ResponseEntity<byte[]> generate(
            @Valid @RequestBody LabelRequest request,
            @RequestHeader(name = USERSCRIPT_HEADER, required = false) String userscriptVersion) {
        userscript.seen(userscriptVersion);
        boolean testMode = postNordConfig.isTestMode();
        GeneratedLabel label;
        try {
            List<String> missing = settings.missing();
            if (!missing.isEmpty()) {
                throw new IllegalStateException("Fyll i under Inställningar i Cardmarket Shipping först: "
                        + String.join(", ", missing) + ".");
            }
            label = postNordService.generateLabel(request);
        } catch (RuntimeException e) {
            history.add(request, null, testMode, Outcome.FAILED, e.getMessage());
            throw e;
        }
        if (!testMode) {
            elin.count(request);
        }

        HttpHeaders headers = new HttpHeaders();
        if (label.trackingNumber() != null) {
            headers.set(TRACKING_HEADER, label.trackingNumber());
        }

        String printError = null;
        if (printerConfig.isEnabled()) {
            try {
                printerService.print(label.zpl());
                history.add(request, label, testMode, Outcome.PRINTED, null);
                return ResponseEntity.ok().headers(headers).build();
            } catch (RuntimeException e) {
                log.error("Printing failed for order '{}' — falling back to download", request.orderId(), e);
                printError = e.getMessage();
            }
        }

        history.add(request, label, testMode, Outcome.SENT_TO_BROWSER, printError);
        headers.set(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"label-" + request.orderId() + ".zpl\"");
        return ResponseEntity.ok().headers(headers).body(label.zpl());
    }

}
