package com.mythicmarket.cardmarketshipping.app;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Inställningsfilen {@code .env}: rader med NAMN=värde i UTF-8. Kommentarer, ordning och okända rader
 * behålls när programmet sparar.
 */
public final class SettingsFile {

    private SettingsFile() {
    }

    public static Map<String, String> read(Path file) throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        if (!Files.isRegularFile(file)) {
            return values;
        }
        Properties properties = new Properties();
        properties.load(new StringReader(withoutBom(Files.readString(file, StandardCharsets.UTF_8))));
        properties.stringPropertyNames().forEach(name -> values.put(name, properties.getProperty(name)));
        return values;
    }

    /** Ändrar bara de angivna raderna. Skrivs via en temporär fil så att ett avbrott inte förstör den gamla. */
    public static void update(Path file, Map<String, String> changes) throws IOException {
        List<String> lines = new ArrayList<>(Files.isRegularFile(file)
                ? withoutBom(Files.readString(file, StandardCharsets.UTF_8)).lines().toList()
                : List.of());
        Map<String, String> remaining = new LinkedHashMap<>(changes);
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).strip();
            int equals = line.indexOf('=');
            if (equals < 1 || line.startsWith("#") || line.startsWith("!")) {
                continue;
            }
            String name = line.substring(0, equals).strip();
            if (changes.containsKey(name)) {
                lines.set(i, name + "=" + escape(changes.get(name)));
                remaining.remove(name);
            }
        }
        remaining.forEach((name, value) -> lines.add(name + "=" + escape(value)));

        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".ny");
        Files.writeString(temp, String.join("\r\n", lines) + "\r\n", StandardCharsets.UTF_8);
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
    }

    private static String escape(String value) {
        return value == null ? "" : value.replaceAll("[\\r\\n]+", " ").strip().replace("\\", "\\\\");
    }

    private static String withoutBom(String text) {
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }
}
