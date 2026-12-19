package com.mythicmarket.cardmarketshipping.service;

import com.mythicmarket.cardmarketshipping.config.LabelSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class SafetyDeclarationAppenderTest {

    private static final String LABEL = "^XA\n^LL592\n^CI28\n^XA\n^FO40,515\n^FDhello^FS\n^XZ";
    private static final LocalDate DATE = LocalDate.of(2026, 12, 13);

    private static SafetyDeclarationAppender appender(int lengthMm, String signature) {
        return new SafetyDeclarationAppender(new LabelSettings(true, lengthMm), new SignatureImage(signature));
    }

    @Test
    void placesDeclarationAtBottomOfLongLabel() {
        String zpl = appender(190, "").append(LABEL, "DE", DATE);
        int top = 190 * 8 - SafetyDeclarationAppender.BOTTOM_MARGIN - SafetyDeclarationAppender.BLOCK_HEIGHT;

        assertTrue(zpl.contains("^LL" + (top + SafetyDeclarationAppender.BLOCK_HEIGHT)));
        assertFalse(zpl.contains("^LL592"));
        assertTrue(zpl.contains("^FO20," + top + "^GB"));
        assertTrue(zpl.contains("SÄKERHETSDEKLARATION"));
        assertTrue(zpl.contains("2026-12-13"));
        assertFalse(zpl.contains("^GFA"));
        assertTrue(zpl.endsWith("^XZ"));
    }

    @Test
    void neverOverlapsShortLabel() {
        String zpl = appender(80, "").append(LABEL, "DE", DATE);
        assertTrue(zpl.contains("^FO20," + (592 + SafetyDeclarationAppender.GAP) + "^GB"));
    }

    @Test
    void leavesDomesticAndNonEuLabelsAlone() {
        SafetyDeclarationAppender appender = appender(190, "");
        assertEquals(LABEL, appender.append(LABEL, "SE", DATE));
        assertEquals(LABEL, appender.append(LABEL, "NO", DATE));
        assertEquals(LABEL, appender.append(LABEL, "GB", DATE));
    }

    @Test
    void canBeTurnedOff() {
        assertEquals(LABEL, new SafetyDeclarationAppender(new LabelSettings(false, 190), new SignatureImage("")).append(LABEL, "DE", DATE));
    }

    @Test
    void addsLabelLengthWhenMissing() {
        String zpl = appender(80, "").append("^XA^FO40,500^FDx^FS^XZ", "FR", DATE);
        int length = 560 + SafetyDeclarationAppender.GAP + SafetyDeclarationAppender.BLOCK_HEIGHT;
        assertTrue(zpl.startsWith("^XA^LL" + length));
    }

    @Test
    void missingSignatureFileIsIgnored() {
        String zpl = appender(190, "does-not-exist.png").append(LABEL, "DE", DATE);
        assertTrue(zpl.contains("SÄKERHETSDEKLARATION"));
        assertFalse(zpl.contains("^GFA"));
    }

    @Test
    void printsSignatureFromImageFile(@TempDir Path dir) throws Exception {
        BufferedImage image = new BufferedImage(400, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 400, 200);
        g.setColor(Color.BLACK);
        g.fillRect(50, 80, 300, 40);
        g.dispose();
        Path file = dir.resolve("signature.png");
        ImageIO.write(image, "png", file.toFile());

        String zpl = appender(190, file.toString()).append(LABEL, "DE", DATE);
        assertTrue(zpl.contains("^GFA,"));
        assertTrue(zpl.indexOf("^GFA,") < zpl.lastIndexOf("^XZ"));
    }

    @Test
    void imageIsCroppedAndScaledToFit() {
        BufferedImage image = new BufferedImage(1000, 1000, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.BLACK);
        g.fillRect(100, 450, 800, 100); // 8:1, resten genomskinligt
        g.dispose();

        ZplImage zplImage = ZplImage.fromImage(image, 440, 80);
        assertEquals(440, zplImage.width());
        assertEquals(55, zplImage.height());
        assertEquals(55 * 440 / 8, zplImage.bits().length);
        int black = 0;
        for (byte b : zplImage.bits()) {
            black += Integer.bitCount(b & 0xFF);
        }
        assertTrue(black > 440 * 55 * 0.9, "nästan hela rutan ska vara svart, var " + black);
        assertTrue(zplImage.toGraphicField().startsWith("^GFA,3025,3025,55,"));
        assertEquals("^GFA,3025,3025,55,".length() + 3025 * 2, zplImage.toGraphicField().length());
    }
}
