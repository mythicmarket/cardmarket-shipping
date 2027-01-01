package com.mythicmarket.cardmarketshipping.config;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Det eLIN-filen behöver utöver kundnumret, som är samma som i bokningarna. */
@Configuration(proxyBeanMethods = false)
@ConfigurationProperties(prefix = "elin")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ElinSettings {

    /** PostNord-tjänsten som betalas via eLIN. Rek och spårade brev faktureras på bokningen. */
    private String serviceCode = "UX";
    /** Inlämningsställets nummer, sex siffror. */
    private String ssid = "";
    /** Måste vara upplagd och aktiv under Företagsuppgifter i eLIN, skriven likadant. */
    private String contactPerson = "";
    private String url = "https://elinonline.postnord.se/elin/MainModule.html?locale=sv";
}
