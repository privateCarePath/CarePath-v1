package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.carepath.share.ShareLanguage;

/**
 * What the patient reads before they agree: who asks, which clinics can be shared, and the text itself.
 *
 * @param shareUntil when the sharing ends if they agree
 * @param expiresAt  when the code stops working
 * @param sharedNow  what this patient already shares with this doctor, which a yes replaces; left out when nothing
 * @param trial      true or left out: the page says that this is for made-up data only
 */
public record RecordShareOfferResponse(String doctorName, String doctorSpecialty, String clinic,
                                       List<OfferedClinic> clinics, Consent consent, OffsetDateTime shareUntil,
                                       OffsetDateTime expiresAt, SharedNow sharedNow, Boolean trial) {

    public record OfferedClinic(long id, String name) {
    }

    public record SharedNow(List<String> clinics, OffsetDateTime until) {
    }

    /** {@code version} goes back with the answer, so that the patient agrees to the text they read. */
    public record Consent(String version, ShareLanguage language, String text) {
    }

    @Override
    public String toString() {
        return "RecordShareOfferResponse[]";
    }
}
