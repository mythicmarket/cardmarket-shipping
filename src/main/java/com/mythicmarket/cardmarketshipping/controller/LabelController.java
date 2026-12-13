package com.mythicmarket.cardmarketshipping.controller;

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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequestMapping("/api/labels")
@RequiredArgsConstructor
public class LabelController {

    private final PostNordService postNordService;
    private final PrinterConfig printerConfig;
    private final PrinterService printerService;

    /** Response header carrying the shipment's tracking number, when PostNord gave one. */
    public static final String TRACKING_HEADER = "X-Tracking-Number";

    @PostMapping(value = "/generate", produces = "application/zpl")
    public ResponseEntity<byte[]> generate(@Valid @RequestBody LabelRequest request) {
        GeneratedLabel label = postNordService.generateLabel(request);
        HttpHeaders headers = new HttpHeaders();
        if (label.trackingNumber() != null) {
            headers.set(TRACKING_HEADER, label.trackingNumber());
        }

        if (printerConfig.isEnabled()) {
            try {
                printerService.print(label.zpl());
                return ResponseEntity.ok().headers(headers).build();
            } catch (RuntimeException e) {
                log.error("Printing failed for order '{}' — falling back to download", request.orderId(), e);
            }
        }

        headers.set(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"label-" + request.orderId() + ".zpl\"");
        return ResponseEntity.ok().headers(headers).body(label.zpl());
    }

}
