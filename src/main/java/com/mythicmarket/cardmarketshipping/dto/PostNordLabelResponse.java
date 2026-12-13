package com.mythicmarket.cardmarketshipping.dto;

import java.util.List;

/**
 * The parts of PostNord's EDI labels response we use. {@code bookingResponse} and
 * {@code itemIds} are kept as plain JSON (maps, lists, strings) on purpose: we only
 * read the item id (tracking number) out of them, and a change in their exact shape
 * must never stop a label from being generated.
 */
public record PostNordLabelResponse(Object bookingResponse, List<LabelPrintoutEntry> labelPrintout) {
    public record LabelPrintoutEntry(Object itemIds, Printout printout) {
    }

    public record Printout(String data) {
    }
}
