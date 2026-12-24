package com.carepath.web.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/** A page of the patient's own access log, newest first; {@code nextCursor} is absent on the last page. */
public record PortalAccessLogPage(List<PortalAccessEntry> items,
                                  @JsonInclude(JsonInclude.Include.NON_NULL) String nextCursor) {
}
