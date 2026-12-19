package com.mythicmarket.cardmarketshipping.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

/**
 * Uppgifterna till tulldeklarationen CN22, en varurad per försändelse.
 *
 * @param value             radens hela värde (inte styckpris), utan frakt
 * @param weightGrams       innehållets vikt, inte fraktsättets maxvikt
 * @param originCountry     landet där varan är tillverkad, ISO-kod
 * @param importerReference mottagarsidans nummer: VOEC, VAT eller EORI; får vara tomt
 * @param vatPaid           true när Cardmarket redan tagit ut mottagarlandets moms
 */
public record CustomsDetails(
        @NotBlank String description,
        @Positive int quantity,
        @Positive double value,
        @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
        @Positive int weightGrams,
        @NotBlank @Pattern(regexp = "\\d{6,10}") String hsCode,
        @NotBlank @Pattern(regexp = "[A-Z]{2}") String originCountry,
        String importerReference,
        boolean vatPaid
) {
}
