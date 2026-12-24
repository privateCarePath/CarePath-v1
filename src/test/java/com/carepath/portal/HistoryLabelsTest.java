package com.carepath.portal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.carepath.review.DisputeReason;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class HistoryLabelsTest {

    /** The patient picked these words on the portal, so the PDF repeats them. */
    @ParameterizedTest
    @EnumSource(DisputeReason.class)
    void theReasons_matchThePortal(DisputeReason reason) throws Exception {
        List<String> lines = Files.readAllLines(Path.of("frontend", "src", "i18n", "messages.ts")).stream()
                .filter(line -> line.contains("'portal.review.reason." + reason + "'")).toList();

        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).endsWith("\"" + HistoryLabels.of(PdfLanguage.AR).reason(reason) + "\",");
        assertThat(lines.get(1)).endsWith("\"" + HistoryLabels.of(PdfLanguage.EN).reason(reason) + "\",");
    }
}
