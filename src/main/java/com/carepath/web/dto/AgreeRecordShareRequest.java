package com.carepath.web.dto;

import java.util.List;

import com.carepath.share.ShareLanguage;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * "I agree": the token, the clinics that were ticked when the patient pressed it, and the version and language of the text
 * they read. There is no "all of them": nothing is agreed to that isn't named (SHR-5). Never printed.
 */
public record AgreeRecordShareRequest(@NotBlank @Size(max = 200) String token,
                                      @NotEmpty @Size(max = 200) List<@NotNull Long> clinicIds,
                                      @NotBlank @Size(max = 40) String consentVersion,
                                      @NotNull ShareLanguage language) {

    @Override
    public String toString() {
        return "AgreeRecordShareRequest[token=[REDACTED]]";
    }
}
