package com.carepath.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The administrator's access log says what was done in words: an action without them shows a line that doesn't. */
class AuditActionWordingTest {

    @ParameterizedTest
    @EnumSource(AuditAction.class)
    void everyAction_hasWordsInBothLanguages(AuditAction action) throws IOException {
        String key = "'accessLog.action." + action + "'";
        String messages = Files.readString(Path.of("frontend/src/i18n/messages.ts"));
        String page = Files.readString(Path.of("frontend/src/screens/access/AccessLogPage.tsx"));

        assertThat(messages.split(key + ":", -1)).as("%s in Arabic and in English", key).hasSize(3);
        assertThat(page).contains(action + ": " + key);
    }
}
