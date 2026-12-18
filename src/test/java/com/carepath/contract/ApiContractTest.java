package com.carepath.contract;

import static org.assertj.core.api.Assertions.fail;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

import com.carepath.service.DomainError;
import com.carepath.web.dto.ErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.RestController;

/**
 * Holds the API to {@code docs/api/contract.txt} (disadvantage #7): a change to any request or
 * response shape, parameter, enum value or error code fails the build until the file is
 * regenerated, so every shape change shows up in the pull request's diff. The mapper is the
 * app's own, with its {@code application.yml} settings.
 */
@JsonTest
class ApiContractTest {

    static final Path CONTRACT = Path.of("docs", "api", "contract.txt");
    static final String REGENERATE = "mvn -q -Dtest=ApiContractTest -Dcontract.update=true test";
    private static final int SHOWN_LINES = 40;

    @Autowired
    private ObjectMapper mapper;

    @Test
    void theApiMatchesTheCommittedContract() throws Exception {
        String actual = ApiContract.render(controllers(), List.of(ErrorResponse.class), mapper, errorCodes());
        if (Boolean.getBoolean("contract.update")) {
            Files.createDirectories(CONTRACT.getParent());
            Files.writeString(CONTRACT, actual, StandardCharsets.UTF_8);
            return;
        }
        String expected = Files.exists(CONTRACT) ? Files.readString(CONTRACT, StandardCharsets.UTF_8) : "";
        if (!expected.equals(actual)) {
            fail("The API contract changed. If this is intended, run: " + REGENERATE + "\n"
                    + (expected.isEmpty() ? CONTRACT + " is missing.\n" : "")
                    + String.join("\n", diff(expected.lines().toList(), actual.lines().toList())));
        }
    }

    private static List<Class<?>> controllers() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        List<Class<?>> controllers = new ArrayList<>();
        for (var candidate : scanner.findCandidateComponents("com.carepath.web")) {
            Class<?> controller = Class.forName(candidate.getBeanClassName());
            // Test-only controllers (the error probe) share the package but are not the API.
            if (!controller.getProtectionDomain().getCodeSource().getLocation().getPath().contains("test-classes")) {
                controllers.add(controller);
            }
        }
        return controllers;
    }

    /**
     * Every service refusal ({@link DomainError}) with its status, and the {@code *_CODE} constants
     * the web layer shares. The generic codes the exception handler writes inline are not listed.
     */
    private static SortedMap<String, String> errorCodes() throws ReflectiveOperationException {
        SortedMap<String, String> codes = new TreeMap<>();
        for (DomainError error : DomainError.values()) {
            codes.put(error.name(), String.valueOf(error.status().value()));
        }
        for (Field field : Class.forName("com.carepath.web.ErrorCodes").getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class
                    && field.getName().endsWith("_CODE")) {
                field.setAccessible(true);
                codes.putIfAbsent((String) field.get(null), "");
            }
        }
        return codes;
    }

    /** The lines that differ, {@code -} from the file and {@code +} from the code, at most 40. */
    static List<String> diff(List<String> expected, List<String> actual) {
        int[][] lcs = new int[expected.size() + 1][actual.size() + 1];
        for (int i = expected.size() - 1; i >= 0; i--) {
            for (int j = actual.size() - 1; j >= 0; j--) {
                lcs[i][j] = expected.get(i).equals(actual.get(j)) ? lcs[i + 1][j + 1] + 1
                        : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            }
        }
        List<String> out = new ArrayList<>();
        int i = 0;
        int j = 0;
        while ((i < expected.size() || j < actual.size()) && out.size() < SHOWN_LINES) {
            if (i < expected.size() && j < actual.size() && expected.get(i).equals(actual.get(j))) {
                i++;
                j++;
            } else if (j < actual.size() && (i == expected.size() || lcs[i][j + 1] >= lcs[i + 1][j])) {
                out.add("+" + actual.get(j++));
            } else {
                out.add("-" + expected.get(i++));
            }
        }
        return out;
    }
}
