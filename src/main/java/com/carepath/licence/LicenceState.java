package com.carepath.licence;

/** Where one licence request stands. {@code REPLACED}: the doctor sent another number while it waited. */
public enum LicenceState {
    PENDING, VERIFIED, REJECTED, WITHDRAWN, REPLACED
}
