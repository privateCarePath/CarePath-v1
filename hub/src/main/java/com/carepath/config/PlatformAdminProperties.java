package com.carepath.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The platform admin {@link com.carepath.service.PlatformAdminSeeder} creates on
 * startup: {@code PLATFORM_ADMIN_EMAIL} and {@code PLATFORM_ADMIN_PASSWORD}. The
 * password is a required secret (min 12, dev default rejected).
 */
@ConfigurationProperties(prefix = "carepath.platform-admin")
public class PlatformAdminProperties {

    private String email;

    private String password;

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    @Override
    public String toString() {
        return "PlatformAdminProperties[redacted]";
    }
}
