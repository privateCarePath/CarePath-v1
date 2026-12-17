package com.carepath.web.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/** A page of a patient's access log, newest first; {@code nextCursor} is absent on the last page. */
public record AccessLogPage(List<AccessLogEntry> items,
                            @JsonInclude(JsonInclude.Include.NON_NULL) String nextCursor) {
}
