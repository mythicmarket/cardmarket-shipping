package com.mythicmarket.cardmarketshipping.app;

import com.mythicmarket.cardmarketshipping.util.CountryUtil;

import java.util.Comparator;
import java.util.Set;

/**
 * En rad i fakturaunderlaget: 1:a-klassbrev till en zon, upp till en viktgräns. PostNords artikel är zonens kod
 * tillsammans med viktgränsen som nummer (artikellistan i eLIN, 2027-01-01).
 */
public record ElinRow(Zone zone, int maxGrams) implements Comparable<ElinRow> {

    /** Viktgränserna, samma för alla zoner. */
    static final int[] LIMITS = {50, 100, 250, 500, 1000, 2000};

    public enum Zone {
        SWEDEN("100", "Inrikes"),
        EU("105", "Europa, EU"),
        EUROPE("2003376", "Europa, ej EU"),
        WORLD("106", "Utanför Europa");

        private static final Set<String> EUROPE_CODES = Set.of(
                "AD", "AL", "BA", "BY", "CH", "FO", "GB", "GI", "IS", "LI", "MC", "MD", "ME", "MK", "NO", "RS",
                "RU", "SM", "TR", "UA", "VA", "XK");

        final String articleCode;
        final String title;

        Zone(String articleCode, String title) {
            this.articleCode = articleCode;
            this.title = title;
        }

        static Zone of(String countryName) {
            String code = CountryUtil.toIsoCode(countryName);
            if ("SE".equals(code)) return SWEDEN;
            if (CountryUtil.OTHER_EU_COUNTRIES.contains(code)) return EU;
            return EUROPE_CODES.contains(code) ? EUROPE : WORLD;
        }
    }

    public static ElinRow of(Zone zone, int grams) {
        for (int limit : LIMITS) {
            if (grams <= limit) {
                return new ElinRow(zone, limit);
            }
        }
        throw new IllegalArgumentException("Ett brev får väga högst 2 kg.");
    }

    @Override
    public int compareTo(ElinRow other) {
        return Comparator.comparing(ElinRow::zone).thenComparingInt(ElinRow::maxGrams).compare(this, other);
    }
}
