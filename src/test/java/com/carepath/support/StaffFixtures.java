package com.carepath.support;

import java.util.UUID;

import com.carepath.domain.StaffType;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Builds clinics and staff directly in the database for staff-endpoint tests. */
public final class StaffFixtures {

    private final JdbcTemplate jdbc;

    public StaffFixtures(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** One staff member: their person, credential and a grant. */
    public record Member(long facilityId, long personId, long userId, long grantId, StaffType type) {

        /** Authenticated as this member, holding exactly this grant's type. */
        public RequestPostProcessor auth() {
            return TestAuthentication.staff(userId, personId, facilityId, type);
        }
    }

    public long verifiedClinic() {
        return PlatformFixtures.facility(jdbc, "VERIFIED");
    }

    public Member active(long facilityId, StaffType type) {
        return member(facilityId, type, "ACTIVE", true);
    }

    public Member pending(long facilityId, StaffType type) {
        return member(facilityId, type, "PENDING", false);
    }

    public Member member(long facilityId, StaffType type, String grantStatus, boolean userActive) {
        String email = "staff-" + UUID.randomUUID() + "@example.test";
        long person = jdbc.queryForObject("INSERT INTO person (full_name, email) VALUES ('Staff Person', ?) RETURNING id",
                Long.class, email);
        long user = jdbc.queryForObject("INSERT INTO app_user (facility_id, person_id, full_name, email, password_hash, "
                        + "active) VALUES (?, ?, 'Staff Person', ?, ?, ?) RETURNING id", Long.class,
                facilityId, person, email, userActive ? "$2a$10$fixturefixturefixturefixturefixturefixturefixturefix" : null,
                userActive);
        long grant = jdbc.queryForObject("INSERT INTO staff_role (person_id, clinic_id, app_user_id, staff_type, status, "
                        + "specialty, rejected_reason) VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id", Long.class,
                person, facilityId, user, type.name(), grantStatus, type == StaffType.DOCTOR ? "General Practice" : null, reason(grantStatus));
        Member member = new Member(facilityId, person, user, grant, type);
        checked(member, type, grantStatus);
        return member;
    }

    /** An ACTIVE doctor whose licence nobody has checked: they have sent nothing. */
    public Member uncheckedDoctor(long facilityId) {
        Member member = active(facilityId, StaffType.DOCTOR);
        jdbc.update("DELETE FROM doctor_licence WHERE app_user_id = ?", member.userId());
        return member;
    }

    /** A licence request of the member's login in this state; the refused ones say why. */
    public long licence(Member member, String state, String number) {
        boolean decided = !"PENDING".equals(state) && !"REPLACED".equals(state);
        return jdbc.queryForObject("INSERT INTO doctor_licence (clinic_id, app_user_id, syndicate, number, state, "
                        + "decided_at, reason) VALUES (?, ?, 'DOCTORS', ?, ?, CASE WHEN ? THEN now() END, ?) RETURNING id",
                Long.class, member.facilityId(), member.userId(), number, state, decided,
                decided && !"VERIFIED".equals(state) ? "the card is not theirs" : null);
    }

    /**
     * A doctor who works here has had their licence checked, unless a test is about that. Tests of older
     * migrations run on databases without the table.
     */
    private void checked(Member member, StaffType type, String grantStatus) {
        if (type == StaffType.DOCTOR && "ACTIVE".equals(grantStatus)
                && jdbc.queryForObject("SELECT to_regclass('doctor_licence') IS NOT NULL", Boolean.class)
                && jdbc.queryForObject("SELECT count(*) FROM doctor_licence WHERE app_user_id = ?", Long.class,
                        member.userId()) == 0) {
            licence(member, "VERIFIED", "FX" + member.userId());
        }
    }

    /** Another grant for the same person and login, in the member's clinic. */
    public long grant(Member member, StaffType type, String grantStatus) {
        long grant = jdbc.queryForObject("INSERT INTO staff_role (person_id, clinic_id, app_user_id, staff_type, status, "
                        + "specialty, rejected_reason) VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING id", Long.class,
                member.personId(), member.facilityId(), member.userId(), type.name(), grantStatus,
                type == StaffType.DOCTOR ? "General Practice" : null, reason(grantStatus));
        checked(member, type, grantStatus);
        return grant;
    }

    /** A rejected grant always says why. */
    private static String reason(String grantStatus) {
        return "REJECTED".equals(grantStatus) ? "left the clinic" : null;
    }

    /** The same person with a login and an ACTIVE role in another clinic too. */
    public Member alsoIn(long otherClinic, Member member, StaffType type) {
        long user = jdbc.queryForObject("INSERT INTO app_user (facility_id, person_id, full_name, email, password_hash, "
                        + "active) SELECT ?, person_id, full_name, email, password_hash, active FROM app_user WHERE id = ? "
                        + "RETURNING id", Long.class, otherClinic, member.userId());
        Member there = new Member(otherClinic, member.personId(), user, 0, type);
        return new Member(otherClinic, member.personId(), user, grant(there, type, "ACTIVE"), type);
    }

    /** An open (unused, not superseded) invite link for the member's login, valid for a day. */
    public long openInvite(Member member) {
        return jdbc.queryForObject("INSERT INTO invite_token (facility_id, user_id, token_hash, expires_at) "
                        + "VALUES (?, ?, ?, now() + interval '1 day') RETURNING id", Long.class,
                member.facilityId(), member.userId(), "fixture-" + UUID.randomUUID());
    }

    /** An open invite link for the member's login; returns the token in it. */
    public String inviteToken(Member member) {
        String raw = com.carepath.security.Tokens.newOpaqueToken();
        jdbc.update("UPDATE invite_token SET token_hash = ? WHERE id = ?", com.carepath.security.Tokens.sha256Hex(raw),
                openInvite(member));
        return raw;
    }

    /** Gives the member's credential this real password (BCrypt). */
    public void password(Member member, String rawPassword, org.springframework.security.crypto.password.PasswordEncoder encoder) {
        jdbc.update("UPDATE app_user SET password_hash = ? WHERE id = ?", encoder.encode(rawPassword), member.userId());
    }

    public String email(Member member) {
        return jdbc.queryForObject("SELECT email FROM app_user WHERE id = ?", String.class, member.userId());
    }

    public String status(long grantId) {
        return jdbc.queryForObject("SELECT status FROM staff_role WHERE id = ?", String.class, grantId);
    }

    public int activeAdmins(long facilityId) {
        return jdbc.queryForObject("SELECT count(*) FROM staff_role WHERE clinic_id = ? AND staff_type = 'ADMIN' "
                + "AND status = 'ACTIVE'", Integer.class, facilityId);
    }
}
