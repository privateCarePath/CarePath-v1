package com.carepath.service;

import org.springframework.http.HttpStatus;

/**
 * The fixed outcomes a service can refuse with. Each has a status, a stable
 * code, and a constant message: nothing request-derived ever reaches the
 * response (D7).
 *
 * <p>Cross-facility lookups answer with the plain NOT_FOUND variants, never a
 * 403, so a caller cannot learn that a row exists in another facility (TEN-R4,
 * TEN-R8).
 */
public enum DomainError {

    FACILITY_NOT_FOUND(HttpStatus.NOT_FOUND, "No such facility"),
    /** The facility was not in a state this decision may leave (STF-R11), including the loser of a race. */
    FACILITY_STATE_CHANGED(HttpStatus.CONFLICT,
            "The facility is no longer in a state this decision applies to; reload and try again"),
    STAFF_ROLE_NOT_FOUND(HttpStatus.NOT_FOUND, "No such staff role"),
    STAFF_ROLE_NOT_ACTIVE(HttpStatus.CONFLICT, "This staff role is not active"),
    LAST_ADMIN(HttpStatus.CONFLICT, "A clinic must keep at least one active administrator"),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "No such user"),
    /** One answer for unknown email, wrong password, inactive credential and no ACTIVE grant (AUTH-R9, R11). */
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Invalid email or password"),
    /** Same message for PENDING, REJECTED and SUSPENDED (AUTH-R10). */
    FACILITY_NOT_VERIFIED(HttpStatus.FORBIDDEN,
            "This facility has not yet been verified. Please wait for review to complete before signing in."),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "Invalid or expired refresh token"),
    /** The session was ended, by a new password for one. The security filter answers with the same. */
    SESSION_REVOKED(HttpStatus.UNAUTHORIZED, "Your session is no longer valid. Please sign in again."),
    /** Not a 401: the session is fine, and a screen must not sign the person out for a typing mistake. */
    CURRENT_PASSWORD_WRONG(HttpStatus.BAD_REQUEST, "The current password is wrong"),
    /** The code the rate limit filter uses, for a limit that is counted per login. */
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "Too many tries; please wait and try again"),
    /** Unknown, used, superseded and expired invites all look the same. */
    INVITE_INVALID(HttpStatus.BAD_REQUEST, "This invite link is invalid or has expired"),
    EMAIL_TAKEN(HttpStatus.CONFLICT, "A user with this email already exists in this facility"),
    /** Their past visits carry this login's name, so it is reopened, never given to someone else (STP-10). */
    FORMER_STAFF_EMAIL(HttpStatus.CONFLICT, "Someone who used to work here has this email; invite them again instead"),
    /** Active, or invited and not yet joined. */
    STAFF_STILL_HERE(HttpStatus.CONFLICT, "This person already works here or has an open invite"),
    USER_ALREADY_ACTIVE(HttpStatus.CONFLICT, "This user has already accepted an invite"),
    /** Whoever sits at a signed-in administrator's screen could take the account over with it. */
    OWN_PASSWORD_LINK(HttpStatus.CONFLICT, "Change your own password in My account"),
    STAFF_ROLE_NOT_PENDING(HttpStatus.CONFLICT, "This staff role is not a pending invite"),
    DOCTOR_SPECIALTY_REQUIRED(HttpStatus.BAD_REQUEST, "A doctor needs a specialty"),
    FACILITY_LICENSE_EXISTS(HttpStatus.CONFLICT, "Another clinic already holds this licence number"),
    VERIFICATION_CHECKS_REQUIRED(HttpStatus.BAD_REQUEST,
            "Confirm the licence, the clinic phone and the address before verifying"),
    FACILITY_DETAILS_INCOMPLETE(HttpStatus.UNPROCESSABLE_ENTITY,
            "This clinic has no licence number or no phone, so it cannot be verified"),
    /** Wrong length, characters, birth date or governorate. Never echoes the input (D17). */
    NATIONAL_ID_INVALID(HttpStatus.BAD_REQUEST, "This is not a valid national ID number"),
    PERSON_NOT_FOUND(HttpStatus.NOT_FOUND, "No such person"),
    /** Not an active receptionist or administrator of this clinic (D17). Revoking needs an administrator. */
    IDENTITY_CHECK_NOT_ALLOWED(HttpStatus.FORBIDDEN,
            "Only receptionists and clinic administrators can verify identity"),
    /** The person already has a fingerprint and the card typed is not it. */
    NATIONAL_ID_MISMATCH(HttpStatus.CONFLICT, "This ID card does not match the person's record"),
    /** The card's fingerprint belongs to another person. */
    NATIONAL_ID_IN_USE(HttpStatus.CONFLICT, "This ID is already registered to another person"),
    IDENTITY_NOT_VERIFIED(HttpStatus.CONFLICT, "This person's identity is not verified"),
    /** Per staff member, 30 an hour by default; counts every attempt, refused ones too. */
    IDENTITY_CHECK_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "Too many identity checks; please wait and try again"),
    PATIENT_NOT_FOUND(HttpStatus.NOT_FOUND, "No such patient"),
    PATIENT_EXISTS(HttpStatus.CONFLICT, "This patient is already registered at this clinic"),
    PATIENT_HAS_ID(HttpStatus.CONFLICT, "This file already has an ID"),
    PATIENT_FILE_LINKED(HttpStatus.CONFLICT, "This file is linked to another one; use that one"),
    PATIENT_NOT_LINKED(HttpStatus.CONFLICT, "This file is not linked"),
    PATIENT_LINK_NEEDS_ID(HttpStatus.CONFLICT, "The other file has no ID yet; add its ID first"),
    POSSIBLE_DUPLICATE(HttpStatus.CONFLICT,
            "A patient with the same name and mobile or birth date is already registered; confirm to register anyway"),
    MINOR_NOT_SUPPORTED_IN_BETA(HttpStatus.UNPROCESSABLE_ENTITY,
            "Patients under 21 cannot be registered yet"),
    ADULT_ATTESTATION_REQUIRED(HttpStatus.BAD_REQUEST,
            "Confirm that the patient is 21 or older to register them by passport"),
    IMMUTABLE_FIELD(HttpStatus.BAD_REQUEST, "This detail comes from the patient's ID and cannot be changed"),
    INVALID_PATIENT_SEARCH(HttpStatus.BAD_REQUEST,
            "Search by national ID, file number, or a name with a mobile number, birth date or sex"),
    PATIENT_LOOKUP_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "Too many ID lookups; please wait and try again"),
    INVALID_PAGINATION(HttpStatus.BAD_REQUEST, "This page request is not valid"),
    /** Another clinic's, or a line that isn't there; for a correction also a "none known", which has nothing to correct. */
    ALLERGY_NOT_FOUND(HttpStatus.NOT_FOUND, "No such allergy"),
    /** Somebody corrected or removed the line first, or an allergy written since outdated it (ALG-5). */
    ALLERGY_CHANGED(HttpStatus.CONFLICT, "This line has changed; reload to see it"),
    ALLERGY_LISTED(HttpStatus.CONFLICT, "This allergy is already on the list"),
    ALLERGY_STANDS(HttpStatus.CONFLICT, "This patient has an allergy on the list"),
    ALLERGY_LIMIT(HttpStatus.CONFLICT, "This list is full"),
    /** ALG-9: about the caller's own person. */
    SELF_ALLERGY(HttpStatus.CONFLICT, "Nobody can change the allergies in their own file"),
    /** The token says doctor or nurse, but neither grant is active at this clinic any more. */
    CARE_GRANT_REQUIRED(HttpStatus.FORBIDDEN, "Only an active doctor or nurse at this clinic can do this"),
    /** Another clinic's, or in a list that isn't the caller's to see (APT-1). */
    APPOINTMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "No such appointment"),
    /** Not an active doctor of this clinic, or one whose list isn't the caller's to see. */
    APPOINTMENT_DOCTOR_NOT_FOUND(HttpStatus.NOT_FOUND, "No such doctor at this clinic"),
    /** Somebody changed it since the caller read it (APT-6). */
    APPOINTMENT_CHANGED(HttpStatus.CONFLICT, "This appointment has changed; reload to see it"),
    APPOINTMENT_STEP_INVALID(HttpStatus.BAD_REQUEST, "This can't be done with an appointment in this state"),
    APPOINTMENT_EXISTS(HttpStatus.CONFLICT, "This patient already has an appointment with this doctor on this day"),
    APPOINTMENT_DAY_INVALID(HttpStatus.BAD_REQUEST, "Choose a day from today to a year ahead"),
    APPOINTMENT_NOT_TODAY(HttpStatus.CONFLICT, "This can't be done on this day"),
    APPOINTMENT_LIST_FULL(HttpStatus.CONFLICT, "This doctor's list for this day is full"),
    APPOINTMENT_NEEDS_FILE(HttpStatus.CONFLICT, "Register the patient first"),
    /** "Next", with nobody to call (QUE-5). */
    APPOINTMENT_NONE_WAITING(HttpStatus.CONFLICT, "Nobody is waiting for this doctor"),
    /** One patient with a doctor at a time (QUE-6). */
    APPOINTMENT_DOCTOR_BUSY(HttpStatus.CONFLICT, "The doctor has a patient; finish or send them back first"),
    /** One doctor at a time for a patient (QUE-3). */
    APPOINTMENT_ELSEWHERE(HttpStatus.CONFLICT, "This patient is with or waiting for another doctor"),
    /** About the doctor whose list it is, to anyone; {@link #DOCTOR_NOT_VERIFIED} is to the doctor (QUE-8). */
    APPOINTMENT_DOCTOR_UNVERIFIED(HttpStatus.CONFLICT, "This doctor's syndicate licence isn't verified"),
    /** The token says doctor, nurse or receptionist, but none of these grants is active here any more. */
    DESK_GRANT_REQUIRED(HttpStatus.FORBIDDEN, "Only active staff of this clinic can do this"),
    VISIT_NOT_FOUND(HttpStatus.NOT_FOUND, "No such visit"),
    /** VIS-R5: about the doctor's own person, for a visit and a correction alike. */
    SELF_VISIT(HttpStatus.CONFLICT, "A doctor cannot record or correct a visit about themselves"),
    VISIT_EMPTY(HttpStatus.BAD_REQUEST, "A visit needs a diagnosis or notes"),
    /** More than five minutes ahead of the server's clock. */
    VISIT_IN_FUTURE(HttpStatus.BAD_REQUEST, "A visit cannot be dated in the future"),
    /** The token says DOCTOR but the grant is no longer ACTIVE at this clinic. */
    DOCTOR_GRANT_REQUIRED(HttpStatus.FORBIDDEN, "Only an active doctor at this clinic can do this"),
    VISIT_ALREADY_VOIDED(HttpStatus.CONFLICT, "This visit is already voided"),
    VISIT_VOIDED(HttpStatus.CONFLICT, "A voided visit cannot be corrected"),
    /** The card check would attach a national ID to them (D17), which a passport file does not carry. */
    PORTAL_NEEDS_NATIONAL_ID(HttpStatus.CONFLICT,
            "Portal access needs a patient registered with a national ID"),
    /** No match at this clinic in the last 24 hours, or a mismatch since. */
    PORTAL_CARD_CHECK_NEEDED(HttpStatus.CONFLICT, "The patient's ID card must be checked here first"),
    PORTAL_NOT_LINKED(HttpStatus.NOT_FOUND, "This patient has no portal access at this clinic"),
    /** Unknown, used, replaced or expired: the page says to ask the clinic for a new one. */
    PORTAL_SETUP_INVALID(HttpStatus.BAD_REQUEST, "This setup link is invalid or has expired"),
    PORTAL_EMAIL_TAKEN(HttpStatus.CONFLICT, "This email is already used by another portal account"),
    PORTAL_VISITS_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "Too many visit reads; please wait and try again"),
    PORTAL_PDF_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "Too many downloads; please wait and try again"),
    /** Every place to print is taken. */
    PORTAL_PDF_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "The server is busy; please try again in a minute"),
    /** The same patient's last file is still being made. */
    PORTAL_PDF_IN_PROGRESS(HttpStatus.CONFLICT, "Your file is still being prepared; please try again in a minute"),
    PORTAL_HISTORY_TOO_LONG(HttpStatus.CONFLICT, "This history is too long for one file"),
    VISIT_ALREADY_REVIEWED(HttpStatus.CONFLICT, "This visit has already been reviewed"),
    /** The version being reviewed has since been corrected. */
    VISIT_CHANGED(HttpStatus.CONFLICT, "This visit has been corrected; reload to see it"),
    DISPUTE_DETAIL_REQUIRED(HttpStatus.BAD_REQUEST, "Say what is wrong to report this visit for another reason"),
    /** Wrong, too old, or tried too often: one answer for all. */
    EMAIL_CODE_WRONG(HttpStatus.BAD_REQUEST, "This code is wrong or has expired"),
    /** The provider refused, didn't answer, or none is set up. */
    EMAIL_NOT_SENT(HttpStatus.SERVICE_UNAVAILABLE, "The email could not be sent; please try again in a few minutes"),
    /** Used, too old, older than the password, or the person no longer works here: one answer for all. */
    RESET_LINK_INVALID(HttpStatus.BAD_REQUEST, "This link is invalid or has expired"),
    /** The doctor's syndicate licence isn't verified now (LIC-1). */
    DOCTOR_NOT_VERIFIED(HttpStatus.FORBIDDEN, "Your syndicate licence must be verified before you can do this"),
    /** A verified licence is changed only by the operator, who withdraws it (LIC-8). */
    LICENCE_VERIFIED(HttpStatus.CONFLICT, "Your licence is already verified"),
    /** The operator's: no such licence request. */
    LICENCE_NOT_FOUND(HttpStatus.NOT_FOUND, "No such licence request"),
    /** The doctor sent another number, or someone else decided first (LIC-9). */
    LICENCE_CHANGED(HttpStatus.CONFLICT, "This request has changed; reload to see it"),
    LICENCE_CHECKS_REQUIRED(HttpStatus.BAD_REQUEST, "Both checks are needed to verify a doctor"),
    /** Not open now, or never was, or another doctor's or patient's: one answer for all (SHR-14). */
    RECORD_SHARE_NOT_FOUND(HttpStatus.NOT_FOUND, "Nothing is shared here now"),
    /** Expired, used, refused, replaced, unknown, or made for another patient: one answer for all (SHR-2, SHR-4). */
    RECORD_SHARE_REQUEST_INVALID(HttpStatus.BAD_REQUEST, "This code doesn't work, or has expired"),
    /** A clinic removed the patient's access after the page was opened. */
    RECORD_SHARE_CLINICS_CHANGED(HttpStatus.CONFLICT, "Your clinics have changed; reload to see them"),
    RECORD_SHARE_TEXT_CHANGED(HttpStatus.CONFLICT, "The text has changed; reload to read it"),
    /** No report to answer: an unknown visit, another clinic's, and one nobody reported alike. */
    DISPUTE_NOT_FOUND(HttpStatus.NOT_FOUND, "No such report"),
    /** REV-6: a staff member who is the patient that reported it. */
    OWN_REPORT(HttpStatus.CONFLICT, "You reported this visit as its patient; someone else has to handle it");

    private final HttpStatus status;
    private final String message;

    DomainError(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus status() {
        return status;
    }

    public String message() {
        return message;
    }
}
