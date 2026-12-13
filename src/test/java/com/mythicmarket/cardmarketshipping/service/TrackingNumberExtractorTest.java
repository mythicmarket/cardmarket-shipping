package com.mythicmarket.cardmarketshipping.service;

import com.mythicmarket.cardmarketshipping.dto.PostNordLabelResponse;
import com.mythicmarket.cardmarketshipping.dto.PostNordLabelResponse.LabelPrintoutEntry;
import com.mythicmarket.cardmarketshipping.dto.PostNordLabelResponse.Printout;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class TrackingNumberExtractorTest {

    @Test
    void readsItemIdFromLabelPrintout() {
        var response = new PostNordLabelResponse(null, List.of(new LabelPrintoutEntry(
                List.of(Map.of("itemId", "LA137877363SE")), new Printout("^XA^XZ"))));
        assertEquals("LA137877363SE", TrackingNumberExtractor.extract(response, "^XA^XZ"));
    }

    @Test
    void fallsBackToBookingResponseIds() {
        var booking = Map.of("idInformation", List.of(Map.of(
                "ids", List.of(Map.of("idType", "itemId", "value", "LA137877363SE")))));
        var response = new PostNordLabelResponse(booking, List.of(new LabelPrintoutEntry(null, new Printout("^XA^XZ"))));
        assertEquals("LA137877363SE", TrackingNumberExtractor.extract(response, "^XA^XZ"));
    }

    @Test
    void fallsBackToS10NumberInZpl() {
        String zpl = "^XA^FO50,50^BCN,100^FDLA137877363SE^FS^FO50,200^FDLA 137 877 363 SE^FS^XZ";
        var response = new PostNordLabelResponse(null, List.of(new LabelPrintoutEntry(null, new Printout(zpl))));
        assertEquals("LA137877363SE", TrackingNumberExtractor.extract(response, zpl));
    }

    @Test
    void returnsNullWithoutTrackingNumber() {
        var response = new PostNordLabelResponse(null, List.of(new LabelPrintoutEntry(null, new Printout("^XA^FDHello^FS^XZ"))));
        assertNull(TrackingNumberExtractor.extract(response, "^XA^FDHello^FS^XZ"));
    }
}
