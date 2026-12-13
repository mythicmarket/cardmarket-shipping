package com.mythicmarket.cardmarketshipping.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lägger PostNords säkerhetsdeklaration (nedre delen av CN22-blanketten) längst ner på etiketten
 * för brev till andra EU-länder, mellan två klipplinjer. Datumet fylls i vid utskrift och
 * signaturen läses från en bildfil om den finns. Etiketten förlängs med {@code ^LL}.
 */
@Component
@Slf4j
public class SafetyDeclarationAppender {

    /** EU-länder utom Sverige: dit krävs säkerhetsdeklaration men ingen tulldeklaration. */
    static final Set<String> EU_COUNTRY_CODES = Set.of(
            "AT", "BE", "BG", "CY", "CZ", "DE", "DK", "EE", "ES", "FI", "FR", "GR", "HR", "HU",
            "IE", "IT", "LT", "LU", "LV", "MT", "NL", "PL", "PT", "RO", "SI", "SK");

    static final String SWEDISH_TEXT = "Jag som är avsändare av denna försändelse, vars namn och adress finns "
            + "på försändelsen, försäkrar att innehållet är korrekt beskrivet, då det har angivits, och att "
            + "försändelsen inte innehåller farligt gods eller artiklar som är förbjudna att postbefordra "
            + "enligt lag eller andra bestämmelser.";

    static final String ENGLISH_TEXT = "I, the undersigned, whose name and address are given on the item, "
            + "certify that the particulars given in this declaration, if stated, are correct and that this "
            + "item does not contain any dangerous articles, or articles prohibited by legislation or by "
            + "other regulations.";

    /** Punkter per millimeter (203 dpi). */
    static final int DOTS_PER_MM = 8;
    /** Minsta avstånd från PostNords etikett till övre klipplinjen. */
    static final int GAP = 24;
    /** Marginal mellan nedre klipplinjen och etikettens slut. */
    static final int BOTTOM_MARGIN = 24;
    /** Deklarationens höjd från övre till under nedre klipplinjen, ca 45 mm. */
    static final int BLOCK_HEIGHT = 356;

    static final int SIGNATURE_X = 330;
    static final int SIGNATURE_MAX_WIDTH = 440;
    static final int SIGNATURE_MAX_HEIGHT = 80;

    private static final Pattern LABEL_LENGTH = Pattern.compile("\\^LL(\\d+)");
    private static final Pattern FIELD_ORIGIN_Y = Pattern.compile("\\^F[OT]\\d+(?:\\.\\d+)?,(\\d+)");

    private final boolean enabled;
    private final int stockLengthDots;
    private final Path signatureImage;

    private Path cachedSignaturePath;
    private long cachedSignatureModified;
    private ZplImage cachedSignature;

    public SafetyDeclarationAppender(
            @Value("${labels.safety-declaration-enabled:true}") boolean enabled,
            @Value("${labels.length-mm:190}") int stockLengthMm,
            @Value("${labels.signature-image:signature.png}") String signatureImage) {
        this.enabled = enabled;
        this.stockLengthDots = stockLengthMm * DOTS_PER_MM;
        this.signatureImage = signatureImage == null || signatureImage.isBlank() ? null : Path.of(signatureImage);
    }

    public String append(String zpl, String countryCode, LocalDate date) {
        if (!enabled || zpl == null || countryCode == null || !EU_COUNTRY_CODES.contains(countryCode)) {
            return zpl;
        }
        int end = zpl.lastIndexOf("^XZ");
        if (end < 0) {
            log.warn("Label has no ^XZ — safety declaration not added");
            return zpl;
        }
        // Längst ner på etiketten, men aldrig ovanpå PostNords del.
        int top = Math.max(labelLength(zpl) + GAP, stockLengthDots - BOTTOM_MARGIN - BLOCK_HEIGHT);
        int newLength = top + BLOCK_HEIGHT;

        String result = zpl.substring(0, end) + block(top, date, signature()) + zpl.substring(end);
        Matcher length = LABEL_LENGTH.matcher(result);
        if (length.find()) {
            result = length.replaceAll(Matcher.quoteReplacement("^LL" + newLength));
        } else {
            result = result.replaceFirst("\\^XA", Matcher.quoteReplacement("^XA^LL" + newLength));
        }
        return result;
    }

    /** Signaturen ur bildfilen, omläst när filen ändras; null om den saknas eller inte går att läsa. */
    synchronized ZplImage signature() {
        if (signatureImage == null || !Files.isRegularFile(signatureImage)) {
            return null;
        }
        try {
            long modified = Files.getLastModifiedTime(signatureImage).toMillis();
            if (!signatureImage.equals(cachedSignaturePath) || modified != cachedSignatureModified) {
                cachedSignature = ZplImage.fromFile(signatureImage, SIGNATURE_MAX_WIDTH, SIGNATURE_MAX_HEIGHT);
                cachedSignaturePath = signatureImage;
                cachedSignatureModified = modified;
                log.info("Signature loaded from '{}' ({}x{} dots)", signatureImage.toAbsolutePath(),
                        cachedSignature.width(), cachedSignature.height());
            }
            return cachedSignature;
        } catch (Exception e) {
            log.warn("Could not read signature image '{}': {}", signatureImage.toAbsolutePath(), e.getMessage());
            return null;
        }
    }

    /** PostNords längd ur {@code ^LL}, annars uppskattad ur lägsta fältets position. */
    static int labelLength(String zpl) {
        int max = 0;
        Matcher length = LABEL_LENGTH.matcher(zpl);
        while (length.find()) {
            max = Math.max(max, Integer.parseInt(length.group(1)));
        }
        if (max > 0) {
            return max;
        }
        Matcher field = FIELD_ORIGIN_Y.matcher(zpl);
        while (field.find()) {
            max = Math.max(max, Integer.parseInt(field.group(1)));
        }
        return max + 60;
    }

    static String block(int top, LocalDate date, ZplImage signature) {
        StringBuilder zpl = new StringBuilder("^FX ===== SAFETY DECLARATION^FS");
        dashedLine(zpl, top);
        field(zpl, 40, top + 14, 20, "SÄKERHETSDEKLARATION / SECURITY DECLARATION");
        textBlock(zpl, 40, top + 44, 20, 4, 2, SWEDISH_TEXT);
        textBlock(zpl, 40, top + 138, 17, 4, 1, ENGLISH_TEXT);
        field(zpl, 40, top + 222, 18, "Datum / Date:");
        field(zpl, 40, top + 250, 26, date.toString());
        field(zpl, SIGNATURE_X, top + 222, 18, "Avsändarens namnteckning / Sender's signature:");
        int lineY = top + 326;
        if (signature != null) {
            // Nederkant mot linjen, som en riktig namnteckning.
            zpl.append("^FO").append(SIGNATURE_X).append(',').append(lineY - 2 - signature.height())
                    .append(signature.toGraphicField()).append("^FS");
        }
        zpl.append("^FO").append(SIGNATURE_X).append(',').append(lineY).append("^GB")
                .append(SIGNATURE_MAX_WIDTH).append(",0,2^FS");
        dashedLine(zpl, top + 342);
        return zpl.toString();
    }

    private static void dashedLine(StringBuilder zpl, int y) {
        for (int x = 20; x < 790; x += 24) {
            zpl.append("^FO").append(x).append(',').append(y).append("^GB12,0,2^FS");
        }
    }

    private static void field(StringBuilder zpl, int x, int y, int height, String text) {
        zpl.append("^FO").append(x).append(',').append(y)
                .append("^A0N,").append(height).append(',').append(height)
                .append("^FD").append(text).append("^FS");
    }

    private static void textBlock(StringBuilder zpl, int x, int y, int height, int maxLines, int lineSpacing,
                                  String text) {
        zpl.append("^FO").append(x).append(',').append(y)
                .append("^A0N,").append(height).append(',').append(height)
                .append("^FB730,").append(maxLines).append(',').append(lineSpacing).append(",L,0")
                .append("^FD").append(text).append("^FS");
    }
}
