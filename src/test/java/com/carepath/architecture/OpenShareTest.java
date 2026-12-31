package com.carepath.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import com.carepath.repository.RecordShareRepository;
import com.carepath.repository.RecordShareRequestRepository;
import com.carepath.repository.SharedRecordRepository;
import com.carepath.share.OpenShare;

import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.data.jpa.repository.Query;

/** Staff read another clinic's rows in one place only, and every query there starts from an open share (D32). */
class OpenShareTest {

    private static final String CLINICAL = "(?is).*\\b(visit|visit_review|visit_review_response|voided_visit|allergy_entry"
            + "|allergy_entry_end)\\b.*";

    private static String sql(Method method) {
        Query query = AnnotatedElementUtils.findMergedAnnotation(method, Query.class);
        assertThat(query).as(method.getName() + " has its own SQL").isNotNull();
        return query.value();
    }

    @Test
    void whatWasSharedIsReadOnlyThroughAnOpenShare() {
        Method[] queries = SharedRecordRepository.class.getMethods();
        assertThat(queries).hasSizeGreaterThan(3);
        assertThat(queries).allSatisfy(method -> {
            assertThat(sql(method)).startsWith(OpenShare.FOR_DOCTOR);
            String rest = sql(method).substring(OpenShare.FOR_DOCTOR.length());
            assertThat(rest).as(method.getName()).contains("FROM open_share o").doesNotContainIgnoringCase("UNION");
            if (rest.matches(CLINICAL)) {
                assertThat(rest).as(method.getName()).contains("FROM open_share o\n" + OpenShare.FILES);
            }
        });
    }

    @Test
    void theOtherQueriesAboutSharingNameNoClinicalTable() {
        Stream.of(RecordShareRepository.class, RecordShareRequestRepository.class)
                .flatMap(type -> Arrays.stream(type.getDeclaredMethods()))
                .filter(method -> AnnotatedElementUtils.hasAnnotation(method, Query.class))
                .forEach(method -> assertThat(sql(method)).as(method.getName()).doesNotMatch(CLINICAL));
    }

    /** One service reads the record, so one place logs it. The other asks only whether a share is open. */
    @Test
    void onlyTheseTwoUseTheRepositoryOfSharedRecords() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            List<String> users = files.filter(file -> file.toString().endsWith(".java")).filter(file -> {
                try {
                    return Files.readString(file).contains("import com.carepath.repository.SharedRecordRepository;");
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }).map(file -> file.getFileName().toString()).sorted().toList();
            assertThat(users).containsExactly("RecordShareRequestService.java", "SharedRecordService.java");
        }
    }
}
