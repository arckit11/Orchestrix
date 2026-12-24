package io.orchestrix.api.document;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * A short made-up handbook for trying the pipeline without a PDF at hand. The last page is an image,
 * so that character recognition has something to do.
 */
public final class SamplePdf {

    private record Page(String heading, String body) {
    }

    private static final List<Page> PAGES = List.of(
            new Page("Riverside Library Volunteer Handbook",
                    "Welcome to the Riverside Library. Volunteers keep the library open, friendly and useful for "
                    + "every reader in town. This handbook explains how volunteers help readers, care for books and "
                    + "look after the building. Read it before your first shift and ask the duty librarian about "
                    + "anything that is unclear."),
            new Page("Opening the library",
                    "The duty librarian unlocks the front door at nine. Volunteers switch on the lights, start the "
                    + "lending desk computer and check the book return box. Returned books are scanned before they go "
                    + "back on the shelves, so that readers are not charged for books they have already returned."),
            new Page("Helping readers",
                    "Greet every reader who comes to the desk. Many readers want help finding a book, printing a "
                    + "document or joining the library. When a book is not on the shelf, offer to reserve it. "
                    + "Volunteers never share what a reader has borrowed with anyone else."),
            new Page("Lending and returns",
                    "A reader may borrow up to eight books for three weeks. Books can be renewed twice unless "
                    + "another reader has reserved them. Scan each book and confirm the due date with the reader. "
                    + "Damaged books go on the repair shelf with a note describing the damage."),
            new Page("Caring for books",
                    "Shelve books by their label, fiction by author and other books by subject number. Keep books "
                    + "out of direct sunlight and away from drinks. A torn page can usually be repaired with "
                    + "archival tape, but never use ordinary tape, which yellows and damages paper."),
            new Page("Children's hour",
                    "Story time for children runs on Saturday mornings. Two volunteers are present for every "
                    + "session, and parents stay in the building. Choose books with large pictures, read slowly and "
                    + "leave time for questions."),
            new Page("Safety",
                    "In a fire, sound the alarm, leave by the nearest exit and meet in the car park. Do not stop to "
                    + "collect books or belongings. Report every accident to the duty librarian and record it in "
                    + "the accident book on the same day."),
            new Page("Closing the library",
                    "Tell readers fifteen minutes before closing. Return trolleys to the desk, shut down the "
                    + "computer and check the reading room for forgotten belongings. The duty librarian locks the "
                    + "front door and sets the alarm."));

    private static final String SCANNED = "Scanned notice. The library will close early on the last Friday of "
            + "each month so that volunteers can sort donated books and repair damaged ones. Readers may still "
            + "return books through the return box beside the front door.";

    private SamplePdf() {
    }

    public static byte[] create() throws IOException {
        try (PDDocument document = new PDDocument()) {
            for (Page page : PAGES) {
                write(document, page.heading(), page.body());
            }
            addScannedPage(document);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    private static void write(PDDocument document, String heading, String body) throws IOException {
        PDPage page = new PDPage(PDRectangle.A4);
        document.addPage(page);
        try (PDPageContentStream content = new PDPageContentStream(document, page)) {
            content.beginText();
            content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 20);
            content.newLineAtOffset(56, 760);
            content.showText(heading);
            content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 13);
            content.newLineAtOffset(0, -40);
            for (String line : wrap(body, 70)) {
                content.showText(line);
                content.newLineAtOffset(0, -20);
            }
            content.endText();
        }
    }

    /** Renders a page of text to a picture and keeps only the picture, as a scanner would. */
    private static void addScannedPage(PDDocument document) throws IOException {
        try (PDDocument source = new PDDocument()) {
            write(source, "Monthly closing", SCANNED);
            var image = new PDFRenderer(source).renderImageWithDPI(0, 150, ImageType.GRAY);
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.drawImage(LosslessFactory.createFromImage(document, image), 0, 0,
                        PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight());
            }
        }
    }

    private static List<String> wrap(String text, int width) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (!line.isEmpty() && line.length() + word.length() + 1 > width) {
                lines.add(line.toString());
                line.setLength(0);
            }
            line.append(line.isEmpty() ? "" : " ").append(word);
        }
        lines.add(line.toString());
        return lines;
    }
}
