package com.mythicmarket.cardmarketshipping.app;

import org.slf4j.LoggerFactory;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.PortInUseException;

import javax.swing.JOptionPane;
import java.awt.GraphicsEnvironment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** Startar programmet: en instans åt gången, inställningar ur datamappen, fel i en ruta istället för i tomma luften. */
public final class Launcher {

    /** Starta utan att öppna fönstret (autostart och omstart efter uppdatering). */
    public static final String BACKGROUND = "--background";
    /** Bara servern: ingen ikon vid klockan och inget fönster (utveckling och test). */
    private static final String HEADLESS = "--headless";
    private static final int PORT = 8081;

    private Launcher() {
    }

    public static void launch(Class<?> application, String[] args) {
        boolean background = Arrays.asList(args).contains(BACKGROUND);
        boolean headless = Arrays.asList(args).contains(HEADLESS);
        int port = Integer.getInteger("server.port", PORT);
        if (SingleInstance.isRunning(port)) {
            if (!background) {
                AppWindow.open(port);
            }
            return;
        }
        Path dataDir = AppPaths.dataDir();
        try {
            System.setProperty(AppPaths.DATA_DIR_PROPERTY, dataDir.toString());
            Files.createDirectories(dataDir);
            Path imported = LegacyImport.run(dataDir, LegacyImport.defaultCandidates());

            Map<String, Object> settings = new HashMap<>(SettingsFile.read(AppPaths.settingsFile()));
            settings.put("app.desktop", !headless);
            settings.put("app.open-window", !background && !headless);

            // Spring stänger annars av allt grafiskt i Java.
            new SpringApplicationBuilder(application).headless(false).properties(settings).run();
            if (imported != null) {
                LoggerFactory.getLogger(Launcher.class).info("Imported settings from {}", imported);
            }
        } catch (Exception e) {
            LoggerFactory.getLogger(Launcher.class).error("Could not start", e);
            if (!headless && !GraphicsEnvironment.isHeadless()) {
                JOptionPane.showMessageDialog(null, explain(e, port, dataDir),
                        "Cardmarket Shipping startade inte", JOptionPane.ERROR_MESSAGE);
            }
            System.exit(1);
        }
    }

    private static String explain(Throwable error, int port, Path dataDir) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof PortInUseException) {
                return "Ett annat program använder redan port " + port + ".\n"
                        + "Är den gamla versionen igång (det svarta fönstret)? Stäng den och starta igen.";
            }
        }
        return error.getMessage() + "\n\nDetaljer finns i " + dataDir.resolve("logs");
    }
}
