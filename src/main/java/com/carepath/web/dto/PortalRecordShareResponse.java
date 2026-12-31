package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.carepath.share.ShareEnding;

/**
 * One line of "Who can see my record".
 *
 * @param clinics while it is open, the clinics that can be read now; once it ended, the ones that were agreed to
 * @param open    whether the doctor can read it now
 * @param ended   why it is over; none while it is open
 * @param endedAt none while it is open, and none for CLOSED
 */
public record PortalRecordShareResponse(long id, String doctorName, String doctorSpecialty, String clinic,
                                        List<String> clinics, OffsetDateTime agreedAt, OffsetDateTime until, boolean open,
                                        ShareEnding ended, OffsetDateTime endedAt, Openings openings) {

    /** When the doctor opened it: how often in all, and the newest times, newest first. */
    public record Openings(int total, List<OffsetDateTime> times) {
    }

    @Override
    public String toString() {
        return "PortalRecordShareResponse[id=" + id + "]";
    }
}
