package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.carepath.licence.Syndicate;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A page of doctors' licence requests in one state. {@code waiting} counts everyone who waits, whichever
 * state is shown; {@code nextCursor} is absent on the last page.
 */
public record DoctorReviewPage(List<Item> items, long waiting,
                               @JsonInclude(JsonInclude.Include.NON_NULL) String nextCursor) {

    public record Item(long id,
                       String fullName,
                       long clinicId,
                       String clinicName,
                       @JsonInclude(JsonInclude.Include.NON_NULL) String specialty,
                       Syndicate syndicate,
                       String number,
                       OffsetDateTime sentAt) {

        @Override
        public String toString() {
            return "Item[id=" + id + ", clinicId=" + clinicId + "]";
        }
    }
}
