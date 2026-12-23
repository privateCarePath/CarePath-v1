package com.carepath.web.dto;

import java.util.List;

/**
 * A page of the files that wait for an ID, newest first. {@code total} counts them all;
 * {@code nextCursor} is absent on the last page.
 */
public record WaitingPatientPage(List<WaitingPatient> items, long total, String nextCursor) {
}
