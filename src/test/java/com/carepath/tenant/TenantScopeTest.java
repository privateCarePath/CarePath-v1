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

    /** A0 carry: closing an outer scope while an inner one is still open is a bug, and says so. */
    @Test
    void anOutOfOrderClose_isDetected() {
        TenantScope outer = TenantScope.bind(1L);
        TenantScope inner = TenantScope.bind(2L);

        assertThatThrownBy(outer::close).isInstanceOf(TenantIsolationException.class)
                .hasMessageContaining("out of order");
        // Fail closed: the context is cleared, never left on facility 2 or restored to a stale 1.
        assertThat(TenantContext.get()).isNull();
        assertThatThrownBy(inner::close).isInstanceOf(TenantIsolationException.class);
        assertThat(TenantContext.get()).isNull();
    }
}
