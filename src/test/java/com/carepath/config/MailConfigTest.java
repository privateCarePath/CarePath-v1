package com.carepath.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.carepath.mail.LoggingMailSender;
import com.carepath.mail.MailSender;
import com.carepath.mail.ResendMailSender;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Email is on only with a key, and a key needs a sender. */
class MailConfigTest {

    private final ApplicationContextRunner app = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
            .withUserConfiguration(MailConfig.class);

    @Test
    void withoutAKey_emailIsOff() {
        app.withPropertyValues("carepath.mail.resend-api-key= ", "carepath.mail.from=")
                .run(context -> {
                    assertThat(context.getBean(MailSender.class)).isInstanceOf(LoggingMailSender.class);
                    assertThat(context.getBean(MailSender.class).enabled()).isFalse();
                });
    }

    @Test
    void withAKeyAndASender_itIsOn() {
        app.withPropertyValues("carepath.mail.resend-api-key=re_key", "carepath.mail.from=CarePath <a@b.test>")
                .run(context -> assertThat(context.getBean(MailSender.class)).isInstanceOf(ResendMailSender.class));
    }

    @Test
    void aKeyWithoutASender_refusesToStart_andNeverShowsTheKey() {
        app.withPropertyValues("carepath.mail.resend-api-key=re_secret", "carepath.mail.from= ")
                .run(context -> assertThat(context).getFailure().rootCause()
                        .hasMessageContaining("MAIL_FROM").hasMessageNotContaining("re_secret"));
    }
}
