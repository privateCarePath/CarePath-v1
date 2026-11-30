package com.carepath.web.validation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

/**
 * A password that will be BCrypt-hashed: at most 72 bytes once UTF-8 encoded.
 *
 * <p>BCrypt reads only the first 72 bytes, and Spring Security refuses longer
 * input with an {@code IllegalArgumentException} — which reached the client as a
 * 500. {@code @Size(max = 72)} is not enough on its own: it counts characters,
 * and 72 Arabic characters are 144 bytes. A null is left to {@code @NotBlank}.
 */
@Documented
@Constraint(validatedBy = BcryptPassword.Validator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface BcryptPassword {

    /** BCrypt's input limit, in bytes. */
    int MAX_BYTES = 72;

    String message() default "password must be at most 72 bytes";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<BcryptPassword, String> {
        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            return value == null || value.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES;
        }
    }
}
