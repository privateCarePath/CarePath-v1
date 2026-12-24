package com.carepath.web.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A page of one file's access log, newest first. {@code linkedTo} is the number of the main file a doctor
 * linked this one to, and {@code linkedFiles} are the numbers of the files linked to this one: each has a
 * log of its own. {@code nextCursor} is absent on the last page.
 */
public record AccessLogPage(long fileNo,
                            @JsonInclude(JsonInclude.Include.NON_NULL) Long linkedTo,
                            List<Long> linkedFiles,
                            List<AccessLogEntry> items,
                            @JsonInclude(JsonInclude.Include.NON_NULL) String nextCursor) {
}
