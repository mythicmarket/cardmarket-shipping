package com.mythicmarket.cardmarketshipping.app;

import org.jspecify.annotations.Nullable;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Versions {

    private static final Pattern USERSCRIPT_VERSION = Pattern.compile("(?m)^//\\s*@version\\s+([\\d.]+)");

    private Versions() {
    }

    /** "1.10" är nyare än "1.9". Saknade delar räknas som 0. */
    static boolean isNewer(String candidate, String current) {
        String[] a = candidate.split("\\.");
        String[] b = current.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int difference = Integer.compare(part(a, i), part(b, i));
            if (difference != 0) {
                return difference > 0;
            }
        }
        return false;
    }

    static @Nullable String ofUserscript(String source) {
        Matcher matcher = USERSCRIPT_VERSION.matcher(source);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static int part(String[] parts, int index) {
        if (index >= parts.length) {
            return 0;
        }
        String digits = parts[index].replaceAll("\\D.*$", "");
        return digits.isEmpty() ? 0 : Integer.parseInt(digits);
    }
}
