package com.carepath.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class TenantScopeTest {

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
    }

    @Test
    void nestedScopeRestoresOuter() {
        try (var outer = TenantScope.bind(1L)) {
            try (var inner = TenantScope.bind(2L)) {
                assertThat(TenantContext.get()).isEqualTo(2L);
            }
            assertThat(TenantContext.get()).isEqualTo(1L);
        }
        assertThat(TenantContext.get()).isNull();
    }

    @Test
    void outermostCloseClears() {
        try (var scope = TenantScope.bind(5L)) {
            assertThat(TenantContext.get()).isEqualTo(5L);
        }
        assertThat(TenantContext.isSet()).isFalse();
    }

    @Test
    void closeRestoresEvenWhenBodyThrows() {
        TenantContext.set(1L);
        assertThatThrownBy(() -> {
            try (var scope = TenantScope.bind(2L)) {
                throw new IllegalStateException("boom");
            }
        }).isInstanceOf(IllegalStateException.class);
        assertThat(TenantContext.get()).isEqualTo(1L);
    }

    @Test
    void bindNullIsRejectedLikeTenantContext() {
        assertThatThrownBy(() -> TenantScope.bind(null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(TenantContext.isSet()).isFalse();
    }
}
