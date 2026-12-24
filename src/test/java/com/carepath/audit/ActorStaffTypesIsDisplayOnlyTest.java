package com.carepath.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * {@code access_log.actor_staff_types} records which grants the actor held when the
 * row was written. It is display-only: a grant it names may since have been
 * revoked, so no authorization decision may ever read it. Ported from the legacy
 * test; the allow-list grows only with the access-log read path.
 */
class ActorStaffTypesIsDisplayOnlyTest {

    private static final List<String> SPELLINGS =
            List.of("actorStaffTypes", "actor_staff_types", "ActorStaffTypes");

    static final Set<String> ALLOWED = Set.of(
            "domain/AccessLog.java",
            "audit/AccessLogWriter.java",
            "audit/AccessLogReader.java",
            "repository/AccessLogRepository.java",
            "repository/PortalAccessLogRepository.java",
            "web/dto/AccessLogEntry.java");

    private static final List<String> AUTHORIZATION_CONSTRUCTS = List.of(
            "@PreAuthorize", "@PostAuthorize", "@Secured", "@RolesAllowed",
            "hasRole", "hasAnyRole", "hasAuthority", "hasAnyAuthority",
            "GrantedAuthority", "AccessDecision", "authorities()", ".holds(");

    @Test
    void theColumnIsNamedOnlyWhereItBelongs() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path source : mainSources()) {
            String relative = relative(source);
            if (!ALLOWED.contains(relative)
                    && SPELLINGS.stream().anyMatch(Files.readString(source, StandardCharsets.UTF_8)::contains)) {
                offenders.add(relative);
            }
        }
        assertThat(offenders)
                .as("actor_staff_types is display-only; a new rendering path goes in ALLOWED, "
                        + "an authorization check reads AuthenticatedUser instead")
                .isEmpty();
    }

    @Test
    void theColumnNeverAppearsInAnAuthorizationDecision() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (Path source : mainSources()) {
            List<String> lines = Files.readAllLines(source, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                String trimmed = line.stripLeading();
                if (trimmed.startsWith("*") || trimmed.startsWith("//")) {
                    continue;
                }
                if (SPELLINGS.stream().anyMatch(line::contains)
                        && AUTHORIZATION_CONSTRUCTS.stream().anyMatch(line::contains)) {
                    offenders.add(relative(source) + ":" + (i + 1) + " -> " + line.trim());
                }
            }
        }
        assertThat(offenders).isEmpty();
    }

    @Test
    void theScanIsNotVacuous() throws IOException {
        List<Path> sources = mainSources();
        assertThat(sources).hasSizeGreaterThan(100);
        List<String> naming = new ArrayList<>();
        for (Path source : sources) {
            if (SPELLINGS.stream().anyMatch(Files.readString(source, StandardCharsets.UTF_8)::contains)) {
                naming.add(relative(source));
            }
        }
        // Every allow-listed file still names the column, so the list cannot rot.
        assertThat(naming).containsExactlyInAnyOrderElementsOf(ALLOWED);
    }

    private static Path root() {
        return Path.of(System.getProperty("basedir", ".")).resolve("src/main/java/com/carepath");
    }

    private static List<Path> mainSources() throws IOException {
        try (Stream<Path> files = Files.walk(root())) {
            return files.filter(f -> f.toString().endsWith(".java")).sorted().toList();
        }
    }

    private static String relative(Path source) {
        return root().relativize(source).toString().replace('\\', '/');
    }
}
