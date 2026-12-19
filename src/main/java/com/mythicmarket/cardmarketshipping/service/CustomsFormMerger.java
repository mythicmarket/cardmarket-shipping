package com.mythicmarket.cardmarketshipping.service;

import com.mythicmarket.cardmarketshipping.dto.CustomsDetails;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PostNord skickar CN22 som en egen etikett efter fraktsedeln. Här flyttas den till nedre delen av
 * samma etikett, under en klipplinje, och får datum och namnteckning.
 */
@Component
@Slf4j
public class CustomsFormMerger {

    static final String FORM_START = "^FX CUSTOMS_CN22_V2_LETTER_START^FS";
    static final String FORM_END = "^FX CUSTOMS_CN22_V2_LETTER_END^FS";

    /** Plats mellan fraktsedeln och blanketten för klipplinje och momsrad. */
    static final int GAP = 64;
    static final int BOTTOM_MARGIN = 8;

    // Den tomma ytan ovanför "Date and Sender's signature" i blankettens nedre högra hörn.
    static final int DATE_X = 606;
    static final int DATE_Y = 524;
    static final int SIGNATURE_RIGHT = 824;
    static final int SIGNATURE_BOTTOM = 553;
    static final int SIGNATURE_MAX_WIDTH = 112;
    static final int SIGNATURE_MAX_HEIGHT = 44;

    private static final Pattern FORMAT_COMMANDS = Pattern.compile("\\^XA|\\^XZ|\\^LL\\d+");
    private static final Pattern FIELD_ORIGIN = Pattern.compile("(\\^F[OT]\\d+(?:\\.\\d+)?,)(\\d+)");

    private final int stockLengthDots;
    private final SignatureImage signatureImage;

    public CustomsFormMerger(@Value("${labels.length-mm:190}") int stockLengthMm, SignatureImage signatureImage) {
        this.stockLengthDots = stockLengthMm * SafetyDeclarationAppender.DOTS_PER_MM;
        this.signatureImage = signatureImage;
    }

    public String merge(String zpl, CustomsDetails customs, LocalDate date) {
        int start = zpl == null ? -1 : zpl.indexOf(FORM_START);
        int end = start < 0 ? -1 : zpl.indexOf(FORM_END, start);
        int labelEnd = start < 0 ? -1 : zpl.lastIndexOf("^XZ", start);
        if (end < 0 || labelEnd < 0) {
            log.warn("No separate CN22 form found in PostNord's label, it is printed as it came, without signature");
            return zpl;
        }
        String label = zpl.substring(0, labelEnd);
        String form = zpl.substring(start + FORM_START.length(), end);

        int formHeight = SafetyDeclarationAppender.labelLength(form);
        // Längst ner på etiketten, men aldrig ovanpå fraktsedeln.
        int top = Math.max(SafetyDeclarationAppender.labelLength(label) + GAP,
                stockLengthDots - BOTTOM_MARGIN - formHeight);

        StringBuilder result = new StringBuilder(
                SafetyDeclarationAppender.withLabelLength(label, top + formHeight));
        SafetyDeclarationAppender.dashedLine(result, top - 48);
        if (customs.vatPaid() && customs.importerReference() != null && !customs.importerReference().isBlank()) {
            SafetyDeclarationAppender.field(result, 25, top - 24, 20,
                    "Import VAT paid via Cardmarket (Sammelkartenmarkt GmbH & Co. KG): "
                            + customs.importerReference());
        }
        result.append(moveDown(FORMAT_COMMANDS.matcher(form).replaceAll(""), top));
        SafetyDeclarationAppender.field(result, DATE_X, top + DATE_Y, 18, date.toString());
        ZplImage signature = signatureImage.fit(SIGNATURE_MAX_WIDTH, SIGNATURE_MAX_HEIGHT);
        if (signature != null) {
            result.append("^FO").append(SIGNATURE_RIGHT - signature.width())
                    .append(',').append(top + SIGNATURE_BOTTOM - signature.height())
                    .append(signature.toGraphicField()).append("^FS");
        } else {
            log.warn("No signature image, the CN22 must be signed by hand");
        }
        return result.append("^XZ").toString();
    }

    private static String moveDown(String zpl, int dots) {
        return FIELD_ORIGIN.matcher(zpl).replaceAll(m ->
                Matcher.quoteReplacement(m.group(1) + (Integer.parseInt(m.group(2)) + dots)));
    }
}
