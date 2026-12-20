package com.mythicmarket.cardmarketshipping.app;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Bilderna i mappen dit skannerprogrammet sparar: i vilken ordning de skannades, vad de ska heta i batchen,
 * zip-filen till Scroll Rack och arkivet efteråt. Platsen i batchen är bildens nummer i den här ordningen.
 */
public final class ScanFolder {

    /** Undermappen dit skickade batchar flyttas, så att mappen är tom inför nästa skanning. */
    public static final String ARCHIVE = "Skickade";
    /** En serie är batchens namn före understrecket, t.ex. QQ3. Understreck skiljer serien från platsen. */
    public static final Pattern SERIES = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,11}");

    private static final Pattern IMAGE = Pattern.compile("(?i).+\\.(jpe?g|png|webp)");
    private static final Pattern NUMBERED = Pattern.compile("^(.*?)[\\s_-]*(\\d+)$");
    private static final Pattern ENDS_WITH_NUMBER = Pattern.compile("^(.*?)(\\d+)$");

    private ScanFolder() {
    }

    /**
     * @param prefix namnet utan löpnumret, t.ex. QQ3 för QQ3_0001.jpg
     * @param number löpnumret, 0 när namnet saknar ett
     */
    public record Image(Path file, String prefix, long number, Instant saved) {

        public String name() {
            return file.getFileName().toString();
        }
    }

    /**
     * Bilderna direkt i mappen, i skanningsordning: löpnumret i filnamnet. Har bilderna olika namn
     * (sparade i flera omgångar) kommer den omgång som sparades först först.
     */
    public static List<Image> images(@Nullable Path folder) throws IOException {
        if (folder == null || !Files.isDirectory(folder)) {
            return List.of();
        }
        Map<String, List<Image>> byPrefix = new LinkedHashMap<>();
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                String name = file.getFileName().toString();
                if (name.startsWith(".") || !IMAGE.matcher(name).matches() || !Files.isRegularFile(file)) {
                    continue;
                }
                String base = name.substring(0, name.lastIndexOf('.'));
                Matcher numbered = NUMBERED.matcher(base);
                boolean hasNumber = numbered.matches() && numbered.group(2).length() <= 18;
                Image image = new Image(file, hasNumber ? numbered.group(1) : base,
                        hasNumber ? Long.parseLong(numbered.group(2)) : 0, Files.getLastModifiedTime(file).toInstant());
                byPrefix.computeIfAbsent(image.prefix(), _ -> new ArrayList<>()).add(image);
            }
        }
        return byPrefix.values().stream()
                .sorted(Comparator.comparing((List<Image> group) -> group.stream().map(Image::saved)
                                .min(Comparator.naturalOrder()).orElseThrow())
                        .thenComparing(group -> group.getFirst().prefix()))
                .flatMap(group -> group.stream().sorted(Comparator.comparingLong(Image::number).thenComparing(Image::name)))
                .toList();
    }

    /** Namnen bilderna sparades med, utan löpnummer. Fler än ett betyder att ordningen bör kontrolleras. */
    public static List<String> prefixes(List<Image> images) {
        return images.stream().map(Image::prefix).distinct().toList();
    }

    /** QQ3 med 162 bilder blir QQ3_0162. */
    public static String batchName(String series, int count) {
        return series + "_" + String.format(Locale.ROOT, "%04d", count);
    }

    /** Bildens namn i batchen: serien och platsen, t.ex. QQ3_0049.jpg. */
    public static String fileName(String series, int position, Path original) {
        String name = original.getFileName().toString();
        String extension = name.substring(name.lastIndexOf('.')).toLowerCase(Locale.ROOT);
        return batchName(series, position) + extension;
    }

    /** Nästa serie i tur: QQ3 blir QQ4, 1-6 blir 1-7. Tom när serien inte slutar på en siffra. */
    public static String nextSeries(@Nullable String series) {
        Matcher matcher = series == null ? null : ENDS_WITH_NUMBER.matcher(series);
        if (matcher == null || !matcher.matches() || matcher.group(2).length() > 9) {
            return "";
        }
        String digits = matcher.group(2);
        String next = Long.toString(Long.parseLong(digits) + 1);
        return matcher.group(1) + "0".repeat(Math.max(0, digits.length() - next.length())) + next;
    }

    /** Zip med bilderna under sina namn i batchen. Bilderna är redan komprimerade och packas därför som de är. */
    public static void zip(List<Image> images, String series, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        try (OutputStream out = Files.newOutputStream(target); ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.setLevel(Deflater.NO_COMPRESSION);
            int position = 1;
            for (Image image : images) {
                zip.putNextEntry(new ZipEntry(fileName(series, position++, image.file())));
                Files.copy(image.file(), zip);
                zip.closeEntry();
            }
        }
    }

    /**
     * Flyttar bilderna till Skickade\batchnamn under sina namn i batchen. Bilder som inte längre finns hoppas över.
     * Finns mappen redan (samma namn skickat förut) får den nya en siffra efter sig, inget skrivs över.
     */
    public static Path archive(Path folder, List<Path> files, String series, String batchName) throws IOException {
        Path archive = folder.resolve(ARCHIVE);
        Path target = archive.resolve(batchName);
        for (int copy = 2; Files.exists(target); copy++) {
            target = archive.resolve(batchName + " (" + copy + ")");
        }
        Files.createDirectories(target);
        int position = 1;
        for (Path file : files) {
            Path moved = target.resolve(fileName(series, position++, file));
            if (Files.isRegularFile(file)) {
                Files.move(file, moved);
            }
        }
        return target;
    }

    /** Mappen Epson ScanSmart sparar i, läst ur programmets egna inställningar. Null när den inte går att hitta. */
    public static @Nullable Path scanSmartFolder() {
        String appData = System.getenv("APPDATA");
        if (appData == null) {
            return null;
        }
        return scanSmartFolder(Path.of(appData, "EPSON", "ScanSmart", "Core", "settings", "defaultSave.ini"));
    }

    static @Nullable Path scanSmartFolder(Path settings) {
        try {
            if (!Files.isRegularFile(settings)) {
                return null;
            }
            for (String line : Files.readString(settings, StandardCharsets.UTF_16).lines().toList()) {
                if (line.strip().startsWith("TargetFolder=")) {
                    String folder = line.strip().substring("TargetFolder=".length()).strip();
                    return folder.isEmpty() ? null : Path.of(folder);
                }
            }
        } catch (IOException | RuntimeException e) {
            // Filen är ScanSmarts egen och kan se ut hur som helst: då får mappen väljas för hand.
        }
        return null;
    }
}
