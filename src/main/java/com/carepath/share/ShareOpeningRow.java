package com.carepath.share;

import java.time.Instant;

/** One time the doctor opened a share, with how many there were in all. */
public interface ShareOpeningRow {

    Long getShareId();

    Instant getOpenedAt();

    Integer getTotal();
}
