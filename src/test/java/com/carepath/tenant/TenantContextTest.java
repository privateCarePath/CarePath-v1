package com.carepath.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the {@link TenantContext} thread-local holder.
 */
class TenantContextTest {

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
    }

    @Test
    void setGetClear() {
        assertThat(TenantContext.get()).isNull();
        assertThat(TenantContext.isSet()).isFalse();

        TenantContext.set(42L);
        assertThat(TenantContext.get()).isEqualTo(42L);
        assertThat(TenantContext.isSet()).isTrue();

        TenantContext.clear();
        assertThat(TenantContext.get()).isNull();
        assertThat(TenantContext.isSet()).isFalse();
    }

    @Test
    void setNullIsRejectedSoAbsenceIsOnlyEverExpressedByClear() {
        assertThatThrownBy(() -> TenantContext.set(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void tenantIsNotVisibleFromAnotherThread() throws InterruptedException {
        TenantContext.set(7L);

        AtomicReference<Long> seenOnOtherThread = new AtomicReference<>(-1L);
        Thread other = new Thread(() -> seenOnOtherThread.set(TenantContext.get()));
        other.start();
        other.join();

        assertThat(seenOnOtherThread.get()).isNull();
        assertThat(TenantContext.get()).isEqualTo(7L);
    }
}
