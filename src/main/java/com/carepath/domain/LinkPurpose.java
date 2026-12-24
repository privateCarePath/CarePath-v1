package com.carepath.domain;

/** What a one-time staff link is for. */
public enum LinkPurpose {
    /** Join the clinic, or come back to it: sets a password and opens the invited roles. */
    INVITE,
    /** Set a new password. Opens no role. */
    PASSWORD
}
