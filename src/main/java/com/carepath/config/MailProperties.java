package com.carepath.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** The email provider. Without a key, email is off. The key is a secret: it is never logged or shown. */
@ConfigurationProperties(prefix = "carepath.mail")
public class MailProperties {

    private String resendApiKey;
    private String from;
    private String resendUrl = "https://api.resend.com/emails";
    /** The longest wait for one email. */
    private Duration timeout = Duration.ofSeconds(5);

    public String getResendApiKey() {
        return resendApiKey;
    }

    public void setResendApiKey(String resendApiKey) {
        this.resendApiKey = resendApiKey;
    }

    public String getFrom() {
        return from;
    }

    public void setFrom(String from) {
        this.from = from;
    }

    public String getResendUrl() {
        return resendUrl;
    }

    public void setResendUrl(String resendUrl) {
        this.resendUrl = resendUrl;
    }

    public Duration getTimeout() {
        return timeout;
    }

    public void setTimeout(Duration timeout) {
        this.timeout = timeout;
    }
}
