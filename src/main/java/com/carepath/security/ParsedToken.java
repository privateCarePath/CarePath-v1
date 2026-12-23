package com.carepath.security;

/**
 * A verified token's principal. {@link JwtService#parse} returns one of these or
 * throws; there is no "unverified" variant to forget to check.
 */
public sealed interface ParsedToken {

    JwtService.Realm realm();

    /** A staff token: credential, clinic, person and ACTIVE staff types. */
    record Staff(AuthenticatedUser user) implements ParsedToken {
        @Override
        public JwtService.Realm realm() {
            return JwtService.Realm.STAFF;
        }
    }

    /** A platform-admin token. */
    record Platform(PlatformAdminPrincipal admin) implements ParsedToken {
        @Override
        public JwtService.Realm realm() {
            return JwtService.Realm.PLATFORM_ADMIN;
        }
    }

    /** A patient-portal token. */
    record Patient(PatientPrincipal patient) implements ParsedToken {
        @Override
        public JwtService.Realm realm() {
            return JwtService.Realm.PATIENT;
        }
    }
}
