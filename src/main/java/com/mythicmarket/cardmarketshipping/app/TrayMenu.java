package com.mythicmarket.cardmarketshipping.app;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.EventQueue;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.io.InputStream;

/** Ikonen vid klockan. Programmet fortsätter köra när fönstret stängs och avslutas härifrån. */
@Component
@ConditionalOnProperty("app.desktop")
@RequiredArgsConstructor
@Slf4j
public class TrayMenu {

    private final UpdateService updates;
    private final AppExit appExit;
    @Value("${server.port}")
    private int port;
    @Value("${app.open-window:false}")
    private boolean openWindow;
    private volatile @Nullable TrayIcon icon;

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        EventQueue.invokeLater(this::addIcon);
        if (openWindow) {
            AppWindow.open(port);
        }
    }

    private void addIcon() {
        if (!SystemTray.isSupported()) {
            return;
        }
        try (InputStream image = TrayMenu.class.getResourceAsStream("/static/ikon.png")) {
            PopupMenu menu = new PopupMenu();
            menu.add(item("Öppna", () -> AppWindow.open(port)));
            menu.add(item("Sök efter uppdatering", () -> {
                AppWindow.open(port);
                Thread.ofVirtual().start(updates::check);
            }));
            menu.addSeparator();
            menu.add(item("Avsluta", () -> Thread.ofPlatform().start(appExit::exit)));

            TrayIcon added = new TrayIcon(ImageIO.read(image), "Cardmarket Shipping", menu);
            added.setImageAutoSize(true);
            // Dubbelklick på ikonen, eller klick på en notis.
            added.addActionListener(_ -> AppWindow.open(port));
            SystemTray.getSystemTray().add(added);
            icon = added;
        } catch (Exception e) {
            log.warn("Could not add the tray icon", e);
        }
    }

    private static MenuItem item(String text, Runnable action) {
        MenuItem item = new MenuItem(text);
        item.addActionListener(_ -> action.run());
        return item;
    }

    @EventListener
    void updateFound(UpdateService.UpdateAvailable update) {
        TrayIcon current = icon;
        if (current != null) {
            current.displayMessage("Ny version av Cardmarket Shipping",
                    "Version " + update.version() + " finns. Klicka för att uppdatera.", TrayIcon.MessageType.INFO);
        }
    }

    /** Före nedstängningen: när Java väl stänger har AWT redan slutat svara, och då hänger borttagningen programmet. */
    @EventListener(AppExit.Closing.class)
    void remove() {
        TrayIcon current = icon;
        if (current != null) {
            SystemTray.getSystemTray().remove(current);
        }
    }
}
