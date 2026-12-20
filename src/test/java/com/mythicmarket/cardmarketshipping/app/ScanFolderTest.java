package com.mythicmarket.cardmarketshipping.app;

import com.mythicmarket.cardmarketshipping.app.ScanFolder.Image;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;

class ScanFolderTest {

    private static final Instant SAVED = Instant.parse("2026-12-20T10:59:00Z");

    @TempDir
    Path folder;

    private Path image(String name, Instant saved) throws IOException {
        Path file = folder.resolve(name);
        Files.writeString(file, name);
        Files.setLastModifiedTime(file, FileTime.from(saved));
        return file;
    }

    private static List<String> names(List<Image> images) {
        return images.stream().map(Image::name).toList();
    }

    @Test
    void imagesComeInScanOrderByTheirNumber() throws IOException {
        image("QQ3_0010.jpg", SAVED);
        image("QQ3_0002.jpg", SAVED);
        image("QQ3_0001.JPG", SAVED);
        image("QQ3_0100.jpg", SAVED);
        Files.writeString(folder.resolve("desktop.ini"), "");
        Files.writeString(folder.resolve(".dold.jpg"), "");
        Files.createDirectories(folder.resolve(ScanFolder.ARCHIVE).resolve("QQ2_0166"));
        Files.writeString(folder.resolve(ScanFolder.ARCHIVE).resolve("QQ2_0166").resolve("QQ2_0001.jpg"), "");

        List<Image> images = ScanFolder.images(folder);

        assertEquals(List.of("QQ3_0001.JPG", "QQ3_0002.jpg", "QQ3_0010.jpg", "QQ3_0100.jpg"), names(images));
        assertEquals(List.of("QQ3"), ScanFolder.prefixes(images));
    }

    @Test
    void imagesSavedInTwoRoundsKeepTheOrderTheyWereSavedIn() throws IOException {
        image("B_0001.jpg", SAVED);
        image("B_0002.jpg", SAVED);
        image("A_0001.jpg", SAVED.plusSeconds(600));

        List<Image> images = ScanFolder.images(folder);

        assertEquals(List.of("B_0001.jpg", "B_0002.jpg", "A_0001.jpg"), names(images));
        assertEquals(List.of("B", "A"), ScanFolder.prefixes(images));
    }

    @Test
    void aMissingFolderHasNoImages() throws IOException {
        assertTrue(ScanFolder.images(folder.resolve("finns-inte")).isEmpty());
        assertTrue(ScanFolder.images(null).isEmpty());
    }

    @Test
    void namesFollowTheSeries() {
        assertEquals("QQ3_0162", ScanFolder.batchName("QQ3", 162));
        assertEquals("QQ3_0049.jpg", ScanFolder.fileName("QQ3", 49, Path.of("Skanning 12.JPG")));
        assertEquals("QQ4", ScanFolder.nextSeries("QQ3"));
        assertEquals("P10", ScanFolder.nextSeries("P9"));
        assertEquals("1-7", ScanFolder.nextSeries("1-6"));
        assertEquals("A08", ScanFolder.nextSeries("A07"));
        assertEquals("", ScanFolder.nextSeries("hampus"));
        assertEquals("", ScanFolder.nextSeries(null));
    }

    @Test
    void theZipHoldsTheImagesUnderTheirBatchNames() throws IOException {
        image("Dokument_0002.jpg", SAVED);
        image("Dokument_0001.jpg", SAVED);
        Path zip = folder.resolve("ut").resolve("batch.zip");

        ScanFolder.zip(ScanFolder.images(folder), "QQ3", zip);

        List<String> entries = new ArrayList<>();
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                entries.add(entry.getName() + "=" + new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        assertEquals(List.of("QQ3_0001.jpg=Dokument_0001.jpg", "QQ3_0002.jpg=Dokument_0002.jpg"), entries);
    }

    @Test
    void sentImagesMoveToTheArchiveAndNothingIsOverwritten() throws IOException {
        List<Path> first = List.of(image("x_0001.jpg", SAVED), image("x_0002.jpg", SAVED));
        Path archive = ScanFolder.archive(folder, first, "QQ3", "QQ3_0002");

        assertEquals(folder.resolve("Skickade").resolve("QQ3_0002"), archive);
        assertEquals("x_0002.jpg", Files.readString(archive.resolve("QQ3_0002.jpg")));
        assertTrue(ScanFolder.images(folder).isEmpty());

        List<Path> again = List.of(image("x_0001.jpg", SAVED), folder.resolve("borta.jpg"));
        Path second = ScanFolder.archive(folder, again, "QQ3", "QQ3_0002");

        assertEquals(folder.resolve("Skickade").resolve("QQ3_0002 (2)"), second);
        assertTrue(Files.exists(second.resolve("QQ3_0001.jpg")));
        assertFalse(Files.exists(second.resolve("QQ3_0002.jpg")));
        assertEquals("x_0001.jpg", Files.readString(archive.resolve("QQ3_0001.jpg")));
    }

    @Test
    void theScanSmartFolderIsReadFromItsSettings() throws IOException {
        Path settings = folder.resolve("defaultSave.ini");
        Files.writeString(settings, "\uFEFF[Save]\r\nFileFormat=0\r\nTargetFolder=C:\\Skanningar\\F1 #2\r\n[JobSeparation]\r\n",
                StandardCharsets.UTF_16LE);

        assertEquals(Path.of("C:\\Skanningar\\F1 #2"), ScanFolder.scanSmartFolder(settings));
        assertNull(ScanFolder.scanSmartFolder(folder.resolve("saknas.ini")));
    }
}
