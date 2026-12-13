package com.carepath.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.carepath.config.AppProperties;
import com.carepath.security.CarePathSecurityProperties;
import org.junit.jupiter.api.Test;

/** A0 carry: ${APP_BASE_URL:} resolves to "", which must not produce a relative invite link. */
class InviteServiceTest {

    @Test
    void aBlankBaseUrl_isRefusedAtConstruction() {
        AppProperties app = new AppProperties();
        app.setBaseUrl("  ");

        assertThatThrownBy(() -> new InviteService(null, new CarePathSecurityProperties(), app, null, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("carepath.app.base-url");
    }
}
