package io.orchestrix.worker.document;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Font;
import java.awt.image.BufferedImage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class OcrTest {

    @Test
    @DisplayName("Without Tesseract a scanned page is reported as unread, not failed")
    void notInstalled() throws Exception {
        assertThat(new Ocr("no-such-program").read(picture("Hello"))).isEmpty();
    }

    @Test
    @DisplayName("Text is read from a picture")
    void reads() throws Exception {
        assumeTrue(installed(), "Tesseract is not installed");
        assertThat(new Ocr("tesseract").read(picture("LIBRARY CLOSED"))).hasValueSatisfying(
                text -> assertThat(text).contains("LIBRARY", "CLOSED"));
    }

    private static BufferedImage picture(String text) {
        BufferedImage image = new BufferedImage(900, 200, BufferedImage.TYPE_BYTE_GRAY);
        var graphics = image.createGraphics();
        graphics.setColor(Color.WHITE);
        graphics.fillRect(0, 0, 900, 200);
        graphics.setColor(Color.BLACK);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 64));
        graphics.drawString(text, 40, 120);
        graphics.dispose();
        return image;
    }

    private static boolean installed() {
        try {
            return new ProcessBuilder("tesseract", "--version").start().waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }
}
