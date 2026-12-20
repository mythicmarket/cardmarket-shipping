package com.mythicmarket.cardmarketshipping.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.net.URI;

@Configuration
public class CorsConfig implements WebMvcConfigurer {

    private final String scrollRackOrigin;

    public CorsConfig(@Value("${app.scroll-rack-url}") String scrollRackUrl) {
        URI url = URI.create(scrollRackUrl);
        this.scrollRackOrigin = url.getScheme() + "://" + url.getAuthority();
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/labels/**")
                .allowedOrigins(
                        "https://www.cardmarket.com",
                        "http://localhost:8081"
                )
                .allowedMethods("POST")
                .allowedHeaders("Content-Type")
                .exposedHeaders("X-Tracking-Number");
        // Bara Scroll Rack får läsa en batch, och bara med batchens nyckel i adressen.
        registry.addMapping("/api/scan/**")
                .allowedOrigins(scrollRackOrigin)
                .allowedMethods("GET", "POST")
                .allowPrivateNetwork(true);
    }
}
