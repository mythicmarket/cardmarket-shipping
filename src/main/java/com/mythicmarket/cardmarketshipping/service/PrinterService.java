package com.mythicmarket.cardmarketshipping.service;

import com.mythicmarket.cardmarketshipping.config.PrinterConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.print.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class PrinterService {

    private static final Duration LOOKUP_EVERY = Duration.ofSeconds(20);

    private final PrinterConfig printerConfig;
    private List<String> known = List.of();
    private Instant knownAt = Instant.EPOCH;

    public void print(byte[] zpl) {
        String name = printerConfig.getName();
        PrintService printService = Arrays.stream(PrintServiceLookup.lookupPrintServices(null, null))
                .filter(s -> s.getName().equals(name))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "Skrivaren \"%s\" finns inte på datorn. Välj skrivare under Inställningar.".formatted(name)));
        try {
            DocPrintJob job = printService.createPrintJob();
            job.print(new SimpleDoc(zpl, DocFlavor.BYTE_ARRAY.AUTOSENSE, null), null);
            log.info("ZPL sent to printer '{}'", name);
        } catch (PrintException e) {
            log.error("Failed to print to printer '{}'", name, e);
            throw new IllegalStateException("Skrivaren \"%s\" tog inte emot etiketten.".formatted(name), e);
        }
    }

    public List<String> installedPrinters() {
        return Arrays.stream(PrintServiceLookup.lookupPrintServices(null, null)).map(PrintService::getName).toList();
    }

    /** Om den valda skrivaren finns i Windows. Säger inget om den är påslagen eller har papper. */
    public synchronized boolean isChosenPrinterInstalled() {
        if (knownAt.plus(LOOKUP_EVERY).isBefore(Instant.now())) {
            known = installedPrinters();
            knownAt = Instant.now();
        }
        return known.contains(printerConfig.getName());
    }

    /** En kort etikett som bara visar att skrivaren svarar. Bokar ingenting hos PostNord. */
    public void printTestLabel() {
        String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        print(("""
                ^XA^CI28^LL400
                ^FO40,50^GB720,260,4^FS
                ^FO70,85^A0N,56,56^FDTestetikett^FS
                ^FO70,160^A0N,30,30^FDSkrivaren fungerar: å ä ö Å Ä Ö^FS
                ^FO70,205^A0N,30,30^FD%s^FS
                ^FO70,250^A0N,26,26^FDIngen frakt är bokad.^FS
                ^XZ
                """).formatted(time).getBytes(StandardCharsets.UTF_8));
    }
}
