package com.carepath.web.dto;

import java.util.List;

/** A page of the clinic's reports, newest first; {@code nextCursor} is absent on the last page. */
public record DisputePage(List<DisputeReport> items, String nextCursor) {
}
