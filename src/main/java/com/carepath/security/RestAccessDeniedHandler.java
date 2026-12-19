package com.carepath.security;

import java.io.IOException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.carepath.web.dto.ErrorResponse;
import com.carepath.service.GenericError;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;

/**
 * Renders a structured 403 (as JSON) when an <em>authenticated</em> caller is
 * denied access by a filter-level rule. Method-level {@code @PreAuthorize}
 * denials are handled by the {@code GlobalExceptionHandler} instead; this covers
 * the security-filter path so both routes yield the same error shape.
 */
public class RestAccessDeniedHandler implements AccessDeniedHandler {

    private final ObjectMapper objectMapper;

    public RestAccessDeniedHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void handle(HttpServletRequest request,
                       HttpServletResponse response,
                       AccessDeniedException accessDeniedException) throws IOException {
        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        ErrorResponse body = ErrorResponse.withCode(
                HttpStatus.FORBIDDEN.value(),
                "Forbidden",
                "You do not have permission to perform this action",
                GenericError.FORBIDDEN.code());
        objectMapper.writeValue(response.getOutputStream(), body);
    }
}
