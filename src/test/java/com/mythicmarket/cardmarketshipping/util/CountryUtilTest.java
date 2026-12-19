package com.mythicmarket.cardmarketshipping.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CountryUtilTest {

    @Test
    void knowsCardmarketsNameForCzechia() {
        assertEquals("CZ", CountryUtil.toIsoCode("Czech Republic"));
        assertEquals("CZ", CountryUtil.toIsoCode("Czechia"));
    }

    @Test
    void readsOrdinaryCountryNames() {
        assertEquals("SE", CountryUtil.toIsoCode("Sweden"));
        assertEquals("DE", CountryUtil.toIsoCode("Germany"));
    }

    @Test
    void rejectsUnknownCountry() {
        assertThrows(IllegalArgumentException.class, () -> CountryUtil.toIsoCode("Narnia"));
    }
}
