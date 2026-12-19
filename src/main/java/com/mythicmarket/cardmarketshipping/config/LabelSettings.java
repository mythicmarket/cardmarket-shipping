package com.mythicmarket.cardmarketshipping.config;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Läses om vid varje etikett, så ändringar i gränssnittet gäller direkt. */
@Configuration(proxyBeanMethods = false)
@ConfigurationProperties(prefix = "labels")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class LabelSettings {

    private boolean safetyDeclarationEnabled = true;
    private int lengthMm = 190;
}
