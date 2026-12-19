package com.mythicmarket.cardmarketshipping.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class CorsConfig implements WebMvcConfigurer {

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
    }
}
