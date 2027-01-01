package com.carepath.web.dto;

import java.time.OffsetDateTime;

import com.carepath.share.RecordShareState;

/**
 * Where this doctor's request for this file stands.
 *
 * @param until when the code stops working, or when the share ends; none with NONE
 * @param newCodeWaiting true or left out: with OPEN, a newer code still waits for the patient. A refused one counts as
 *                       waiting until its time is over, as with WAITING (SHR-4)
 * @param trial true or left out: the screens say that this is for made-up data only
 */
public record RecordShareStateResponse(RecordShareState state, OffsetDateTime until, Boolean newCodeWaiting,
                                       Boolean trial) {
}
