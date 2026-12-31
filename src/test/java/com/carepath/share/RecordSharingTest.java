package com.carepath.share;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** The one switch of the feature, and what it does at startup (SHR-12). */
class RecordSharingTest {

    @OnlyWhenSharing
    @Configuration
    static class Endpoint {
    }

    @Configuration
    @Import({RecordSharingConfig.class, Endpoint.class})
    static class App {
    }

    private final ApplicationContextRunner app = new ApplicationContextRunner().withUserConfiguration(App.class);

    @Test
    void itIsOffWhenNobodySetIt() {
        app.run(context -> {
            assertThat(context.getBean(RecordSharing.class)).isEqualTo(RecordSharing.OFF);
            assertThat(context).doesNotHaveBean(Endpoint.class);
        });
    }

    @ParameterizedTest
    @CsvSource({"off,OFF,false", "' ',OFF,false", "'',OFF,false", "OFF,OFF,false", "trial,TRIAL,true", "' Trial ',TRIAL,true"})
    void theValues(String value, RecordSharing expected, boolean endpoints) {
        app.withPropertyValues("carepath.record-sharing=" + value).run(context -> {
            assertThat(context.getBean(RecordSharing.class)).isEqualTo(expected);
            assertThat(context.getBeansOfType(Endpoint.class)).hasSize(endpoints ? 1 : 0);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "yes", "trail", "false", "1"})
    void anotherValue_refusesToStart(String value) {
        app.withPropertyValues("carepath.record-sharing=" + value).run(context ->
                assertThat(context).getFailure().rootCause().hasMessageContaining("RECORD_SHARING")
                        .hasMessageContaining("off, trial or on"));
    }

    /** Real patients agree only to a text that the lawyer wrote. */
    @Test
    void on_refusesToStart_whileTheConsentTextIsADraft() {
        app.withPropertyValues("carepath.record-sharing=on").run(context ->
                assertThat(context).getFailure().rootCause().hasMessageContaining("RECORD_SHARING")
                        .hasMessageContaining("draft"));
    }
}
