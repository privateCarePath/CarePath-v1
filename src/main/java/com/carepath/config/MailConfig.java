package com.carepath.config;

import com.carepath.mail.LoggingMailSender;
import com.carepath.mail.MailSender;
import com.carepath.mail.ResendMailSender;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/** Chooses who sends email: Resend when its key is set, nobody otherwise. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MailProperties.class)
public class MailConfig {

    @Bean
    MailSender mailSender(MailProperties properties, ObjectMapper objectMapper) {
        if (!StringUtils.hasText(properties.getResendApiKey())) {
            return new LoggingMailSender();
        }
        if (!StringUtils.hasText(properties.getFrom())) {
            throw new IllegalStateException("RESEND_API_KEY is set, so MAIL_FROM must be set too, "
                    + "like: CarePath <no-reply@your-domain>");
        }
        return new ResendMailSender(properties, objectMapper);
    }
}
