package com.carepath.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** "No". Never printed. */
public record RefuseRecordShareRequest(@NotBlank @Size(max = 200) String token) {

    @Override
    public String toString() {
        return "RefuseRecordShareRequest[token=[REDACTED]]";
    }
}
