package com.mythicmarket.cardmarketshipping.util;

import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

@NoArgsConstructor(access = lombok.AccessLevel.PRIVATE)
@Slf4j
public class CountryUtil {

    /** EU-länder utom Sverige: dit krävs säkerhetsdeklaration men ingen tulldeklaration. */
    public static final Set<String> OTHER_EU_COUNTRIES = Set.of(
            "AT", "BE", "BG", "CY", "CZ", "DE", "DK", "EE", "ES", "FI", "FR", "GR", "HR", "HU",
            "IE", "IT", "LT", "LU", "LV", "MT", "NL", "PL", "PT", "RO", "SI", "SK");

    // Cardmarket's names that differ from Java's English country names (lower case).
    private static final Map<String, String> CARDMARKET_NAMES = Map.of(
            "czech republic", "CZ" // Java says "Czechia"
    );

    public static String toIsoCode(String countryName) {
        String alias = CARDMARKET_NAMES.get(countryName.toLowerCase(Locale.ROOT));
        if (alias != null) {
            return alias;
        }
        for (String iso : Locale.getISOCountries()) {
            if (Locale.of("", iso).getDisplayCountry(Locale.ENGLISH)
                    .equalsIgnoreCase(countryName)) {
                return iso;
            }
        }
        log.error("Unknown country name received from Cardmarket: {}", countryName);
        throw new IllegalArgumentException("Unknown country: " + countryName);
    }
}
