package com.mythicmarket.cardmarketshipping.app;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** Avslutar programmet och ser till att processen verkligen försvinner, annars kan en uppdatering inte byta filerna. */
@Component
@RequiredArgsConstructor
public class AppExit {

    /** Skickas innan nedstängningen börjar, för sådant som inte går att städa medan Java stänger. */
    public record Closing() {
    }

    private static final Duration PATIENCE = Duration.ofSeconds(8);

    private final ApplicationEventPublisher events;

    public void exit() {
        Thread.ofPlatform().daemon().name("exit-watchdog").start(() -> {
            try {
                Thread.sleep(PATIENCE);
            } catch (InterruptedException e) {
                return;
            }
            Runtime.getRuntime().halt(0);
        });
        events.publishEvent(new Closing());
        System.exit(0);
    }
}
