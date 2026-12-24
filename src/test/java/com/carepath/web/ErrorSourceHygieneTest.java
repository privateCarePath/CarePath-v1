package com.carepath.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Source-level guards for the D7 error rules, so a regression fails the build
 * rather than waiting for a request that happens to exercise it.
 */
class ErrorSourceHygieneTest {

    /** Any {@code ${validatedValue...} } interpolation, in any file, however the message is laid out. */
    private static final Pattern VALIDATED_VALUE = Pattern.compile("\\$\\{\\s*validatedValue");

    private static final Path MAIN = Path.of("src/main");

    private static List<Path> mainSources() throws IOException {
        try (Stream<Path> files = Files.walk(MAIN)) {
            return files.filter(Files::isRegularFile)
                    .toList();
        }
    }

    @Test
    void noConstraintMessageInterpolatesTheValidatedValue() throws IOException {
        List<String> offenders = mainSources().stream()
                .filter(p -> VALIDATED_VALUE.matcher(read(p)).find())
                .map(Path::toString).toList();

        assertThat(offenders)
                .as("a constraint message that interpolates ${validatedValue} puts the rejected value in the response")
                .isEmpty();
    }

    @Test
    void nothingCallsTheCodelessErrorResponseFactories() throws IOException {
        List<String> offenders = mainSources().stream()
                .filter(p -> !p.endsWith("ErrorResponse.java"))
                .filter(p -> read(p).contains("ErrorResponse.of("))
                .map(Path::toString).toList();

        assertThat(offenders)
                .as("ErrorResponse.of(...) was deleted in A1 (it left code null); D7 requires ErrorResponse.withCode(...)")
                .isEmpty();
    }

    @Test
    void theScanSeesTheSources() throws IOException {
        assertThat(mainSources()).extracting(Path::toString)
                .anyMatch(p -> p.endsWith("GlobalExceptionHandler.java"));
    }

    /** One character per byte, so a font file reads too. Both searches are for plain ASCII. */
    private static String read(Path path) {
        try {
            return Files.readString(path, StandardCharsets.ISO_8859_1);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
