package com.mythicmarket.cardmarketshipping.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class SafetyDeclarationAppenderTest {

    private static final String LABEL = "^XA\n^LL592\n^CI28\n^XA\n^FO40,515\n^FDhello^FS\n^XZ";
    private static final LocalDate DATE = LocalDate.of(2026, 12, 13);
    private final SafetyDeclarationAppender appender = new SafetyDeclarationAppender(true);

    @Test
    void addsDeclarationBelowLabelForEuCountry() {
        String zpl = appender.append(LABEL, "DE", DATE);
        int length = 592 + SafetyDeclarationAppender.GAP + SafetyDeclarationAppender.BLOCK_HEIGHT;

        assertTrue(zpl.contains("^LL" + length));
        assertFalse(zpl.contains("^LL592"));
        assertTrue(zpl.contains("SÄKERHETSDEKLARATION"));
        assertTrue(zpl.contains("2026-12-13"));
        assertTrue(zpl.indexOf("SÄKERHETSDEKLARATION") < zpl.lastIndexOf("^XZ"));
        assertTrue(zpl.endsWith("^XZ"));
        assertTrue(zpl.contains("^FO20," + (592 + SafetyDeclarationAppender.GAP) + "^GB"));
    }

    @Test
    void leavesDomesticAndNonEuLabelsAlone() {
        assertEquals(LABEL, appender.append(LABEL, "SE", DATE));
        assertEquals(LABEL, appender.append(LABEL, "NO", DATE));
        assertEquals(LABEL, appender.append(LABEL, "GB", DATE));
    }

    @Test
    void canBeTurnedOff() {
        assertEquals(LABEL, new SafetyDeclarationAppender(false).append(LABEL, "DE", DATE));
    }

    @Test
    void addsLabelLengthWhenMissing() {
        String zpl = appender.append("^XA^FO40,500^FDx^FS^XZ", "FR", DATE);
        int length = 560 + SafetyDeclarationAppender.GAP + SafetyDeclarationAppender.BLOCK_HEIGHT;
        assertTrue(zpl.startsWith("^XA^LL" + length));
    }
}
