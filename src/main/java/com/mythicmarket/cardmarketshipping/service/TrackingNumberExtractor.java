package com.mythicmarket.cardmarketshipping.service;

import com.mythicmarket.cardmarketshipping.dto.PostNordLabelResponse;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the tracking number (PostNord item id) of a booked label.
 * <p>
 * Order: {@code labelPrintout[].itemIds} → {@code bookingResponse.idInformation[].ids[].value}
 * → a UPU S10 number (e.g. {@code LA137877363SE}) printed in the ZPL itself.
 */
final class TrackingNumberExtractor {

    /** UPU S10: two letters, nine digits, country code. Also matches inside ZPL's "^FD…". */
    static final Pattern S10 = Pattern.compile("([A-Z]{2})\\s?(\\d{3})\\s?(\\d{3})\\s?(\\d{3})\\s?(SE)");
    private static final Pattern PLAUSIBLE_ID = Pattern.compile("[A-Za-z0-9]{8,40}");

    private TrackingNumberExtractor() {
    }

    static String extract(PostNordLabelResponse response, String zpl) {
        if (response != null && response.labelPrintout() != null) {
            for (PostNordLabelResponse.LabelPrintoutEntry entry : response.labelPrintout()) {
                String id = entry == null ? null : findValue(entry.itemIds(), "itemId");
                if (id != null) return id;
            }
        }
        if (response != null) {
            String id = findValue(response.bookingResponse(), "value");
            if (id != null) return id;
        }
        if (zpl != null) {
            Matcher m = S10.matcher(zpl);
            if (m.find()) return m.group(1) + m.group(2) + m.group(3) + m.group(4) + m.group(5);
        }
        return null;
    }

    /** Depth-first search for the first plausible id stored under {@code key}. */
    private static String findValue(Object node, String key) {
        if (node instanceof Map<?, ?> map) {
            Object direct = map.get(key);
            if (direct instanceof String s && PLAUSIBLE_ID.matcher(s.trim()).matches()) return s.trim();
            for (Object child : map.values()) {
                String found = findValue(child, key);
                if (found != null) return found;
            }
        } else if (node instanceof List<?> list) {
            for (Object child : list) {
                String found = findValue(child, key);
                if (found != null) return found;
            }
        }
        return null;
    }
}
