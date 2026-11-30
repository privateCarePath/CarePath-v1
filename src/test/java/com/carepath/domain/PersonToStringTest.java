package com.carepath.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/**
 * A {@link Person} is logged by accident (a debugger, an exception message, a
 * Hibernate trace). Its {@code toString()} must name the row by id only and never
 * carry the national-ID hash, the ciphertext, the mask, the name or the email.
 *
 * <p>Stands in for legacy {@code NationalIdRedactedInToStringTest} in A1: none of
 * A1's request/response types carries a national ID, so the DTO cases return
 * with the DTOs that do (A4).
 */
class PersonToStringTest {

    @Test
    void rendersIdOnly() {
        Person person = new Person();
        person.setId(42L);
        person.setNationalIdHash("0123456789abcdef".repeat(4));
        person.setNationalIdMasked("••••••••••4567");
        person.setNationalIdEnc("v1:iv:ciphertext".getBytes(StandardCharsets.UTF_8));
        person.setFullName("Mona Ali");
        person.setEmail("mona@example.test");
        person.setPhone("01001234567");

        String rendered = person.toString();

        assertThat(rendered).contains("42")
                .doesNotContain("0123456789abcdef")
                .doesNotContain("4567")
                .doesNotContain("ciphertext")
                .doesNotContain("Mona")
                .doesNotContain("mona@example.test")
                .doesNotContain("01001234567");
    }
}
