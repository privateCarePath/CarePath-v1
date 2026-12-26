package com.carepath.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;

/**
 * How the application's own mapper writes answers and reads requests (BOOT-2, BOOT-3). The library's
 * defaults change between versions without a build error, so the ones CarePath relies on are held here.
 */
@JsonTest
class JsonRulesTest {

    enum Kind {
        FIRST;

        @Override
        public String toString() {
            return "other";
        }
    }

    record Answer(String zebra, Kind kind, LocalDate day, Instant at, BigDecimal price, String apple) {
    }

    record Request(String fullName, boolean adult, int count) {
    }

    record WithId(Long id) {
    }

    @Autowired
    private ObjectMapper mapper;

    @Test
    void anAnswer_keepsItsOrderNamesDatesAndNumbers_andLeavesOutNulls() throws Exception {
        Answer answer = new Answer("z", Kind.FIRST, LocalDate.of(2026, 12, 26),
                Instant.parse("2026-12-26T10:00:00Z"), new BigDecimal("120.50"), null);

        assertThat(mapper.writeValueAsString(answer)).isEqualTo("{\"zebra\":\"z\",\"kind\":\"FIRST\","
                + "\"day\":\"2026-12-26\",\"at\":\"2026-12-26T10:00:00Z\",\"price\":120.50}");
    }

    @Test
    void anEnum_isReadByItsName() throws Exception {
        assertThat(mapper.readValue("\"FIRST\"", Kind.class)).isEqualTo(Kind.FIRST);
        assertThatThrownBy(() -> mapper.readValue("\"other\"", Kind.class))
                .isInstanceOf(InvalidFormatException.class);
    }

    @Test
    void aFieldLeftOutOrNull_readsAsFalseAndZero() throws Exception {
        Request expected = new Request("x", false, 0);

        assertThat(mapper.readValue("{\"full_name\":\"x\"}", Request.class)).isEqualTo(expected);
        assertThat(mapper.readValue("{\"full_name\":\"x\",\"adult\":null,\"count\":null}", Request.class))
                .isEqualTo(expected);
    }

    /** RateLimitPolicy counts sign-ins under the same number (RateLimitFilterTest). */
    @Test
    void aFractionForAnId_readsAsItsWholePart() throws Exception {
        assertThat(mapper.readValue("{\"id\":7.5}", WithId.class)).isEqualTo(new WithId(7L));
    }
}
