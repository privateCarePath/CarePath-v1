package com.carepath.web.dto;

import java.time.OffsetDateTime;

import com.carepath.share.RecordShareState;

/**
 * Where this doctor's request for this file stands.
 *
 * @param until when the code stops working, or when the share ends; none with NONE
 * @param trial true or left out: the screens say that this is for made-up data only
 */
public record RecordShareStateResponse(RecordShareState state, OffsetDateTime until, Boolean trial) {
}
