package com.carepath.web.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.carepath.review.DisputeReason;

/**
 * One report as an administrator sees it. It has no clinical text, and names the patient by file
 * number only.
 *
 * @param id          the report's own: a visit can have two, of a patient it was linked to by mistake and of its own
 * @param visitId     the reported version, which a reply or a withdrawal names
 * @param correctedAt when that version was written, if it is a correction
 * @param withdrawnAt when that version was voided, if it was
 * @param linkUndone  whether that first one: it is shown, but takes no answer and no withdrawal
 */
public record DisputeReport(
        long id,
        long visitId,
        Long fileNo,
        OffsetDateTime visitDatetime,
        OffsetDateTime correctedAt,
        String doctorName,
        DisputeReason reason,
        String detail,
        OffsetDateTime reportedAt,
        boolean answered,
        OffsetDateTime withdrawnAt,
        List<DisputeAnswerView> answers,
        boolean linkUndone) {

    /** The id only: the patient's words never reach a log line. */
    @Override
    public String toString() {
        return "DisputeReport[visitId=" + visitId + ", answered=" + answered + "]";
    }
}
