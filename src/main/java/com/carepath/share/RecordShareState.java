package com.carepath.share;

/** All that the doctor's screen may know (SHR-4). There is no "refused": that would say that there is an account. */
public enum RecordShareState {
    NONE,
    /** The code still works, whatever the patient did with it. */
    WAITING,
    OPEN
}
