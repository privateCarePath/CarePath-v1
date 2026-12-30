package com.carepath.web.dto;

import jakarta.validation.constraints.NotNull;

/** Body of {@code POST /api/v1/appointments/call-next}: the doctor whose next patient goes in. */
public record CallNextRequest(@NotNull Long doctorId) {
}
