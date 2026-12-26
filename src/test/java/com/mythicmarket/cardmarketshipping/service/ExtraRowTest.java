package com.mythicmarket.cardmarketshipping.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ExtraRowTest {

    private static final String NAME = "^FO30,300^A0N,30^FDMarco Test^FS";
    private static final String STREET = "^FO30,380^A0N,30^FDVia Roma 1^FS";

    @Test
    void removesTheCareOfPostNordAddedItself() {
        assertEquals(label("Citofono a sinistra"),
                ExtraRow.of("Citofono a sinistra").cleanLabel(label("c/o Citofono a sinistra")));
        // Tecken som betyder något i ett reguljärt uttryck eller i en ersättning.
        assertEquals(label("Apt. 5 (B) $1"), ExtraRow.of("Apt. 5 (B) $1").cleanLabel(label("c/o Apt. 5 (B) $1")));
    }

    @Test
    void keepsTheCareOfTheBuyerWrote() {
        for (String extra : new String[]{"c/o Anna Andersson", "C/O: Anna Andersson", "\u2105 Anna Andersson"}) {
            assertEquals(label("c/o Anna Andersson"), ExtraRow.of(extra).cleanLabel(label("c/o Anna Andersson")));
        }
    }

    @Test
    void leavesOtherFieldsAlone() {
        // "505" får inte träffa en annan rad som råkar börja med c/o.
        String zpl = label("c/o 505 Company");
        assertEquals(zpl, ExtraRow.of("505").cleanLabel(zpl));
        assertEquals(zpl, ExtraRow.of(null).cleanLabel(zpl));
        assertNull(ExtraRow.of("505").cleanLabel(null));
    }

    private static String label(String extraRow) {
        return "^XA" + NAME + "^FO30,340^A0N,30^FD" + extraRow + "^FS" + STREET + "^XZ";
    }
}
