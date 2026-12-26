package com.mythicmarket.cardmarketshipping.service;

import lombok.extern.slf4j.Slf4j;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cardmarkets extrarad (c/o, företag, lägenhet, "porttelefonen till vänster"). Den går som
 * careOfName: det enda fält PostNord skriver på egen rad mellan namn och gata på alla etiketter.
 * I streets klistras den ihop med gatan ("Musterstraße 1 505"), och companyName tränger undan
 * namnet på inrikesbrev. PostNord skriver alltid "c/o " framför, {@link #cleanLabel} tar bort det
 * när köparen inte har skrivit c/o själv.
 *
 * @param careOf      raden utan inledande "c/o", null när den inte ska ha en egen rad
 * @param afterStreet raden som köparen skrev den, null när den har en egen rad eller är tom
 * @param isCareOf    köparen har själv skrivit "c/o"
 */
@Slf4j
record ExtraRow(String careOf, String afterStreet, boolean isCareOf) {

    /**
     * Längsta raden som får stå för sig själv. PostNord kortar den inte efter etikettens bredd,
     * så en längre läggs efter gatan i stället, där PostNord radbryter.
     */
    static final int MAX_LENGTH = 40;

    private static final Pattern CARE_OF_PREFIX = Pattern.compile("^(?:c/o|\\u2105)[\\s:.]*", Pattern.CASE_INSENSITIVE);

    static ExtraRow of(String optionalStreet) {
        String extra = optionalStreet == null ? "" : optionalStreet.strip();
        Matcher prefix = CARE_OF_PREFIX.matcher(extra);
        boolean isCareOf = prefix.find();
        String text = isCareOf ? extra.substring(prefix.end()).strip() : extra;
        if (text.isEmpty()) {
            return new ExtraRow(null, null, isCareOf);
        }
        return text.length() <= MAX_LENGTH
                ? new ExtraRow(text, null, isCareOf)
                : new ExtraRow(null, extra, isCareOf);
    }

    /** Tar bort PostNords "c/o " framför raden när köparen inte har skrivit det. */
    String cleanLabel(String zpl) {
        if (zpl == null || careOf == null || isCareOf) {
            return zpl;
        }
        Matcher row = Pattern.compile("(\\^FD)c/o\\s+(" + Pattern.quote(careOf) + "\\s*\\^FS)",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(zpl);
        if (!row.find()) {
            log.warn("PostNord's c/o row was not found on the label, it is printed as it came");
            return zpl;
        }
        return row.replaceAll("$1$2");
    }
}
