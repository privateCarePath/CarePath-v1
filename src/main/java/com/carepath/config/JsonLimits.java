package com.carepath.config;

import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;

import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * What the server refuses to read in a JSON body, before any field is validated (REL-2). Jackson turned
 * text into a decimal number in a time that grows with the square of its length (CVE-2026-89407), and the
 * clinic search, which needs no sign-in, has decimal fields. The library is fixed too; these rules hold
 * whatever version it is.
 */
@Configuration
public class JsonLimits {

    /** Twice the longest text the product takes, a visit's notes. */
    public static final int MAX_TEXT = 20_000;

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer strictJson() {
        return builder -> builder.postConfigurer(mapper -> {
            mapper.getFactory().setStreamReadConstraints(mapper.getFactory().streamReadConstraints().rebuild()
                    .maxStringLength(MAX_TEXT).build());
            // A decimal must be sent as a number. Jackson still takes the words "NaN" and "Infinity" as text;
            // they are read without parsing. Whole numbers stay lenient: an id may be sent as text.
            mapper.coercionConfigFor(LogicalType.Float)
                    .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail);
        });
    }
}
