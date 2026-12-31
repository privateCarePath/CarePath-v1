package com.carepath.web.dto;

import com.carepath.share.ShareLanguage;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** The token of the scanned code (from the link's fragment) and the language to read the text in. Never printed. */
public record OpenRecordShareRequest(@NotBlank @Size(max = 200) String token, @NotNull ShareLanguage language) {

    @Override
    public String toString() {
        return "OpenRecordShareRequest[token=[REDACTED]]";
    }
}
