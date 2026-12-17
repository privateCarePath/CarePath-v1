package com.carepath.service;

/** Where a facility's first admin stands, for the platform console. */
public enum FirstAdminStatus {
    /** An invite is open and unexpired. */
    INVITED,
    /** The newest invite expired (or was closed) before it was accepted. */
    INVITE_EXPIRED,
    /** The admin accepted and has a working credential. */
    JOINED,
    /** The facility has no ADMIN grant at all. */
    NONE
}
