package com.mythicmarket.cardmarketshipping.service;

import com.mythicmarket.cardmarketshipping.config.LabelSettings;
import com.mythicmarket.cardmarketshipping.dto.CustomsDetails;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class CustomsFormMergerTest {

    // Samma uppbyggnad som PostNords svar med labelType=small: fraktsedel, sedan CN22 som egen etikett.
    private static final String LABEL = "^XA\n^LL592\n^FX utf-8^FS   ^CI28\n^XA\n^FO40,560\n^FDItem-ID^FS\n^XZ";
    private static final String FORM = "\n^FX CUSTOMS_CN22_V2_LETTER_START^FS\n^XA\n^LL592\n^XA\n^FO10,15\n"
            + "^GB820,572,1,^FS\n^FO610,555\n^FDDate and Sender's signature^FS\n^XZ\n"
            + "^FX CUSTOMS_CN22_V2_LETTER_END^FS\n";
    private static final LocalDate DATE = LocalDate.of(2026, 12, 19);

    private static CustomsDetails customs(String reference, boolean vatPaid) {
        return new CustomsDetails("Trading cards", 7, 18.03, "EUR", 30, "950440", "US", reference, vatPaid);
    }

    private static String merge(int lengthMm, CustomsDetails customs) {
        return new CustomsFormMerger(new LabelSettings(true, lengthMm), new SignatureImage("")).merge(LABEL + FORM, customs, DATE);
    }

    @Test
    void putsFormAtBottomOfTheSameLabel() {
        String zpl = merge(190, customs(null, false));
        int top = 190 * 8 - CustomsFormMerger.BOTTOM_MARGIN - 592;

        assertEquals(zpl.indexOf("^XZ"), zpl.lastIndexOf("^XZ"), "ska bli en enda etikett");
        assertTrue(zpl.endsWith("^XZ"));
        assertTrue(zpl.contains("^LL" + (top + 592)));
        assertFalse(zpl.contains("^LL592"));
        assertTrue(zpl.contains("^FO40,560\n^FDItem-ID"), "fraktsedeln ska ligga kvar");
        assertTrue(zpl.contains("^FO10," + (top + 15) + "\n^GB820"));
        assertTrue(zpl.contains("2026-12-19"));
    }

    @Test
    void neverOverlapsShortLabel() {
        assertTrue(merge(74, customs(null, false)).contains("^FO10," + (592 + CustomsFormMerger.GAP + 15) + "\n"));
    }

    @Test
    void printsCardmarketVatNumberOnlyWhenVatIsPaid() {
        assertTrue(merge(190, customs("GB378677330", true)).contains("GB378677330"));
        assertFalse(merge(190, customs("GB378677330", false)).contains("GB378677330"));
        assertFalse(merge(190, customs("", true)).contains("Import VAT"));
    }

    @Test
    void leavesLabelWithoutSeparateFormAlone() {
        assertEquals(LABEL, new CustomsFormMerger(new LabelSettings(true, 190), new SignatureImage("")).merge(LABEL, customs(null, false), DATE));
    }
}
