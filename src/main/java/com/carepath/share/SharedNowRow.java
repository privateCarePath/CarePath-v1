package com.carepath.share;

import java.time.Instant;

/** A clinic in the share that the patient has open with the doctor who asks again, and when that share ends. */
public interface SharedNowRow {

    String getClinic();

    Instant getExpiresAt();
}
