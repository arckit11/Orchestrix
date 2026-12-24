package io.orchestrix.worker.document;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** Character recognition with the Tesseract program, which is free and runs locally. */
@Component
public class Ocr {

    private static final Logger log = LoggerFactory.getLogger(Ocr.class);

    private final String command;

    public Ocr(@Value("${orchestrix.ocr.command:tesseract}") String command) {
        this.command = command;
    }

    /** @return the recognised text, or empty if Tesseract is not installed */
    public Optional<String> read(BufferedImage image) throws IOException, InterruptedException {
        Path input = Files.createTempFile("page-", ".png");
        Path output = Files.createTempFile("page-", ".txt");
        try {
            ImageIO.write(image, "png", input.toFile());
            ProcessBuilder builder = new ProcessBuilder(command, input.toString(), "stdout", "-l", "eng")
                    .redirectOutput(output.toFile())
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            // One page per job already runs in parallel; more threads per process only slow it down
            builder.environment().put("OMP_THREAD_LIMIT", "1");
            Process process;
            try {
                process = builder.start();
            } catch (IOException e) {
                log.warn("Scanned page left unread because '{}' is not installed", command);
                return Optional.empty();
            }
            try {
                if (!process.waitFor(90, TimeUnit.SECONDS)) {
                    throw new IOException("Character recognition took longer than 90 seconds");
                }
                if (process.exitValue() != 0) {
                    throw new IOException("Character recognition failed with exit code " + process.exitValue());
                }
            } finally {
                process.destroyForcibly();
            }
            return Optional.of(Files.readString(output, StandardCharsets.UTF_8));
        } finally {
            Files.deleteIfExists(input);
            Files.deleteIfExists(output);
        }
    }
}
