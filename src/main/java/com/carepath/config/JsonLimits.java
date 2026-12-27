package com.carepath.config;

import tools.jackson.core.StreamReadConstraints;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.type.LogicalType;

import org.springframework.boot.jackson.autoconfigure.JsonFactoryBuilderCustomizer;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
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
    public JsonFactoryBuilderCustomizer shortText() {
        return factory -> factory.streamReadConstraints(
                StreamReadConstraints.builder().maxStringLength(MAX_TEXT).build());
    }

    /**
     * A decimal must be sent as a number. Jackson still takes the words "NaN" and "Infinity" as text; they are
     * read without parsing. Whole numbers stay lenient: an id may be sent as text.
     */
    @Bean
    public JsonMapperBuilderCustomizer strictDecimals() {
        return builder -> builder.withCoercionConfig(LogicalType.Float, decimals -> decimals
                .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail));
    }
}
