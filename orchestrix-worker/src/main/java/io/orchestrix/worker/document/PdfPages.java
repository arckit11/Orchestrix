package io.orchestrix.worker.document;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Reads and renders single pages. Page numbers start at 1. */
public final class PdfPages {

    private static final float OCR_DPI = 200;
    /** Bounds the memory one page can take, whatever size the PDF claims it is. */
    private static final float MAX_PIXELS = 9_000_000;
    private static final float PREVIEW_WIDTH = 240;
    private static final float PREVIEW_HEIGHT = 340;

    private PdfPages() {
    }

    public static String text(PDDocument document, int page) throws IOException {
        PDFTextStripper stripper = new PDFTextStripper();
        stripper.setSortByPosition(true);
        stripper.setStartPage(page);
        stripper.setEndPage(page);
        return stripper.getText(document);
    }

    /** The page as an image sharp enough for character recognition. */
    public static BufferedImage renderForOcr(PDDocument document, int page) throws IOException {
        PDRectangle box = document.getPage(page - 1).getCropBox();
        float largest = (float) Math.sqrt(MAX_PIXELS / (box.getWidth() * box.getHeight())) * 72;
        return new PDFRenderer(document).renderImageWithDPI(page - 1, Math.min(OCR_DPI, largest), ImageType.GRAY);
    }

    /** A small PNG of the page. */
    public static byte[] preview(PDDocument document, int page) throws IOException {
        PDRectangle box = document.getPage(page - 1).getCropBox();
        float width = box.getWidth();
        float height = box.getHeight();
        if (document.getPage(page - 1).getRotation() % 180 != 0) {
            width = box.getHeight();
            height = box.getWidth();
        }
        float scale = Math.min(PREVIEW_WIDTH / width, PREVIEW_HEIGHT / height);
        BufferedImage image = new PDFRenderer(document).renderImage(page - 1, scale, ImageType.RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
