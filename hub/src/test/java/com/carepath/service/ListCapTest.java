package com.carepath.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

class ListCapTest {

    @Test
    void theQueryLimit_isOneRowBeyondTheCap_soAnOverflowIsVisible() {
        assertThat(ListCap.limit().getPageSize()).isEqualTo(ListCap.MAX + 1);
        assertThat(ListCap.limit().getOffset()).isZero();
    }

    @Test
    void aListThatExactlyFits_isReturnedUnchanged() {
        List<Integer> rows = Collections.nCopies(ListCap.MAX, 1);

        assertThat(ListCap.enforce("payers", rows)).isSameAs(rows);
    }

    @Test
    void oneRowTooMany_failsLoudly_andNeverTruncates() {
        List<Integer> rows = Collections.nCopies(ListCap.MAX + 1, 1);

        assertThatThrownBy(() -> ListCap.enforce("payers", rows))
                .isInstanceOf(ListCapExceededException.class)
                .hasMessageContaining("payers")
                .hasMessageContaining(String.valueOf(ListCap.MAX));
    }
}
