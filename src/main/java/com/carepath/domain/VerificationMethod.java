package com.carepath.domain;

/** How a national-ID card was checked (D17). */
public enum VerificationMethod {
    /** Card typed in by a receptionist or clinic admin who saw it and its holder. */
    CLINIC,
    /** Card photo and selfie checked by a provider. Not used until step 4. */
    PHOTO
}
