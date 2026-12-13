package com.mythicmarket.cardmarketshipping.service;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;

/**
 * Svartvit bild för ZPL ({@code ^GFA}). Mörka pixlar blir svarta, ljusa och genomskinliga blir vita.
 * Bilden beskärs till sitt mörka innehåll och skalas så att den ryms i given bredd och höjd.
 */
public record ZplImage(int width, int height, byte[] bits) {

    private static final int THRESHOLD = 128;

    public static ZplImage fromFile(Path file, int maxWidth, int maxHeight) throws IOException {
        BufferedImage image = ImageIO.read(file.toFile());
        if (image == null) {
            throw new IOException("Not a readable image (use PNG or JPG)");
        }
        return fromImage(image, maxWidth, maxHeight);
    }

    public static ZplImage fromImage(BufferedImage source, int maxWidth, int maxHeight) {
        int minX = source.getWidth(), minY = source.getHeight(), maxX = -1, maxY = -1;
        for (int y = 0; y < source.getHeight(); y++) {
            for (int x = 0; x < source.getWidth(); x++) {
                if (isDark(source.getRGB(x, y))) {
                    minX = Math.min(minX, x);
                    minY = Math.min(minY, y);
                    maxX = Math.max(maxX, x);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        if (maxX < 0) {
            throw new IllegalArgumentException("Image has no dark pixels");
        }
        int cropWidth = maxX - minX + 1, cropHeight = maxY - minY + 1;
        double scale = Math.min((double) maxWidth / cropWidth, (double) maxHeight / cropHeight);
        int width = Math.max(1, (int) Math.round(cropWidth * scale));
        int height = Math.max(1, (int) Math.round(cropHeight * scale));

        BufferedImage gray = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = gray.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(source, 0, 0, width, height, minX, minY, maxX + 1, maxY + 1, Color.WHITE, null);
        g.dispose();

        int bytesPerRow = (width + 7) / 8;
        byte[] bits = new byte[bytesPerRow * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if ((gray.getRGB(x, y) & 0xFF) < THRESHOLD) {
                    bits[y * bytesPerRow + x / 8] |= (byte) (0x80 >> (x % 8));
                }
            }
        }
        return new ZplImage(width, height, bits);
    }

    public int bytesPerRow() {
        return (width + 7) / 8;
    }

    /** {@code ^GFA,...}-kommandot, utan {@code ^FO} och {@code ^FS}. */
    public String toGraphicField() {
        StringBuilder hex = new StringBuilder(bits.length * 2);
        for (byte b : bits) {
            hex.append(Character.toUpperCase(Character.forDigit((b >> 4) & 0xF, 16)))
                    .append(Character.toUpperCase(Character.forDigit(b & 0xF, 16)));
        }
        return "^GFA," + bits.length + "," + bits.length + "," + bytesPerRow() + "," + hex;
    }

    private static boolean isDark(int argb) {
        int alpha = (argb >>> 24) & 0xFF;
        if (alpha < 128) {
            return false;
        }
        int r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
        return 0.299 * r + 0.587 * g + 0.114 * b < THRESHOLD;
    }
}
