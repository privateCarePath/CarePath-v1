package com.carepath.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.carepath.domain.StaffType;
import com.carepath.domain.VerificationMethod;
import com.carepath.security.NationalIdHasher;
import com.carepath.support.IntegrationTest;
import com.carepath.support.StaffFixtures;
import com.carepath.support.StaffFixtures.Member;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The clinic desk check of a physical national-ID card (D17): the number is
 * parsed, hashed and compared, and only the outcome is kept.
 *
 * <p>The database is shared by every test in the run and a fingerprint belongs to
 * one person, so each test takes fresh cards from {@link #newCard()}; the two
 * literal cards are used by one test each.
 */
@ExtendWith(OutputCaptureExtension.class)
class IdentityVerificationServiceIT extends IntegrationTest {

    private static final AtomicInteger CARDS = new AtomicInteger();

    @Autowired
    IdentityVerificationService service;

    @Autowired
    PersonIdentityService persons;

    @Autowired
    NationalIdHasher hasher;

    @Autowired
    JdbcTemplate jdbc;

    StaffFixtures staff;
    long clinic;
    Member receptionist;
    Member admin;

    @BeforeEach
    void setUp() {
        staff = new StaffFixtures(jdbc);
        clinic = staff.verifiedClinic();
        receptionist = staff.active(clinic, StaffType.RECEPTIONIST);
        admin = staff.active(clinic, StaffType.ADMIN);
    }

    @Test
    void receptionistVerifiesAPersonWithoutAFingerprint() {
        long person = newPerson();

        VerificationStatus status = service.verifyAtClinic(person, "29001011234567", clinic, receptionist.grantId());

        assertThat(status.verified()).isTrue();
        assertThat(status.method()).isEqualTo(VerificationMethod.CLINIC);
        assertThat(status.facilityId()).isEqualTo(clinic);
        assertThat(status.at()).isNotNull();
        Map<String, Object> row = personRow(person);
        assertThat(row.get("national_id_hash")).isEqualTo(hasher.hash("29001011234567"));
        assertThat(row.get("date_of_birth")).isEqualTo(java.sql.Date.valueOf(LocalDate.of(1990, 1, 1)));
        assertThat(row.get("gender")).isEqualTo("F");
        assertThat(outcomes(person)).containsExactly("VERIFIED");
    }

    @Test
    void adminMayVerify_doctorAndNurseMayNot() {
        long person = newPerson();
        String card = newCard();
        Member doctor = staff.active(clinic, StaffType.DOCTOR);
        Member nurse = staff.active(clinic, StaffType.NURSE);
        Member elsewhere = staff.active(staff.verifiedClinic(), StaffType.RECEPTIONIST);
        Member revoked = staff.active(clinic, StaffType.RECEPTIONIST);
        jdbc.update("UPDATE staff_role SET status = 'REJECTED', rejected_reason = 'revoked' WHERE id = ?",
                revoked.grantId());

        for (Member m : List.of(doctor, nurse, elsewhere, revoked)) {
            assertRefused(() -> service.verifyAtClinic(person, card, clinic, m.grantId()),
                    DomainError.IDENTITY_CHECK_NOT_ALLOWED);
        }
        assertThat(outcomes(person)).isEmpty();
        assertThat(personRow(person).get("national_id_hash")).isNull();

        assertThat(service.verifyAtClinic(person, card, clinic, admin.grantId()).verified()).isTrue();
    }

    @Test
    void sameCardAgainAddsAVerifiedRow() {
        long person = newPerson();
        String card = newCard();

        service.verifyAtClinic(person, card, clinic, receptionist.grantId());
        VerificationStatus again = service.verifyAtClinic(person, card, clinic, receptionist.grantId());

        assertThat(again.verified()).isTrue();
        assertThat(outcomes(person)).containsExactly("VERIFIED", "VERIFIED");
    }

    @Test
    void differentCardIsAMismatchAndChangesNothing() {
        long person = newPerson();
        String card = newCard();
        service.verifyAtClinic(person, card, clinic, receptionist.grantId());
        Map<String, Object> before = personRow(person);

        assertRefused(() -> service.verifyAtClinic(person, "29501011234565", clinic, receptionist.grantId()),
                DomainError.NATIONAL_ID_MISMATCH);

        assertThat(personRow(person)).isEqualTo(before);
        assertThat(outcomes(person)).containsExactly("VERIFIED", "MISMATCH");
        assertThat(service.status(person).verified()).isFalse();
    }

    @Test
    void cardOfAnotherPersonIsInUse() {
        long a = newPerson();
        long b = newPerson();
        String card = newCard();
        service.verifyAtClinic(a, card, clinic, receptionist.grantId());

        assertRefused(() -> service.verifyAtClinic(b, card, clinic, receptionist.grantId()),
                DomainError.NATIONAL_ID_IN_USE);

        assertThat(personRow(b).get("national_id_hash")).isNull();
        assertThat(outcomes(b)).containsExactly("IN_USE");
        assertThat(service.status(b).verified()).isFalse();
    }

    @Test
    void concurrentChecksOfOneCardOnTwoPeopleVerifyExactlyOne() throws Exception {
        long a = newPerson();
        long b = newPerson();
        String card = newCard();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<VerificationStatus>> results = new ArrayList<>();
            for (long person : new long[] {a, b}) {
                Callable<VerificationStatus> check = () -> {
                    start.await();
                    return service.verifyAtClinic(person, card, clinic, receptionist.grantId());
                };
                results.add(pool.submit(check));
            }
            start.countDown();

            int verified = 0;
            int inUse = 0;
            for (Future<VerificationStatus> result : results) {
                try {
                    if (result.get(60, TimeUnit.SECONDS).verified()) {
                        verified++;
                    }
                } catch (ExecutionException e) {
                    assertThat(e.getCause()).isInstanceOfSatisfying(DomainException.class,
                            ex -> assertThat(ex.error()).isEqualTo(DomainError.NATIONAL_ID_IN_USE));
                    inUse++;
                }
            }
            assertThat(verified).isEqualTo(1);
            assertThat(inUse).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        List<String> all = new ArrayList<>(outcomes(a));
        all.addAll(outcomes(b));
        assertThat(all).containsExactlyInAnyOrder("VERIFIED", "IN_USE");
    }

    @Test
    void invalidNumberWritesNoRow() {
        long person = newPerson();

        assertRefused(() -> service.verifyAtClinic(person, "123", clinic, receptionist.grantId()),
                DomainError.NATIONAL_ID_INVALID);

        assertThat(outcomes(person)).isEmpty();
    }

    @Test
    void numberNeverReachesTheLogs(CapturedOutput output) {
        long a = newPerson();
        long b = newPerson();
        String first = newCard();
        String second = newCard();
        String invalid = "29013451234567";   // month 34

        service.verifyAtClinic(a, first, clinic, receptionist.grantId());
        assertRefused(() -> service.verifyAtClinic(a, second, clinic, receptionist.grantId()),
                DomainError.NATIONAL_ID_MISMATCH);
        assertRefused(() -> service.verifyAtClinic(b, first, clinic, receptionist.grantId()),
                DomainError.NATIONAL_ID_IN_USE);
        assertRefused(() -> service.verifyAtClinic(b, invalid, clinic, receptionist.grantId()),
                DomainError.NATIONAL_ID_INVALID);

        assertThat(output.getAll()).doesNotContain(first, second, invalid);
    }

    @Test
    void adminRevokes_receptionistMayNot() {
        long person = newPerson();
        service.verifyAtClinic(person, newCard(), clinic, receptionist.grantId());

        assertRefused(() -> service.revoke(person, clinic, receptionist.grantId()),
                DomainError.IDENTITY_CHECK_NOT_ALLOWED);
        assertThat(service.status(person).verified()).isTrue();

        service.revoke(person, clinic, admin.grantId());

        assertThat(outcomes(person)).containsExactly("VERIFIED", "REVOKED");
        assertThat(service.status(person).verified()).isFalse();
        assertRefused(() -> service.revoke(person, clinic, admin.grantId()), DomainError.IDENTITY_NOT_VERIFIED);
    }

    @Test
    void unknownPersonIsNotFound() {
        assertRefused(() -> service.verifyAtClinic(Long.MAX_VALUE, newCard(), clinic, receptionist.grantId()),
                DomainError.PERSON_NOT_FOUND);
    }

    private static void assertRefused(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, DomainError error) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DomainException.class,
                ex -> assertThat(ex.error()).isEqualTo(error));
    }

    /** A valid card no other test uses: born 1960-01-01 plus n days, governorate 01, female. */
    private static String newCard() {
        LocalDate born = LocalDate.of(1960, 1, 1).plusDays(CARDS.incrementAndGet());
        return "2" + born.format(DateTimeFormatter.ofPattern("yyMMdd")) + "01" + "234" + "6" + "1";
    }

    private long newPerson() {
        return persons.createWithoutNationalId("Mona Ali", null).getId();
    }

    @Test
    void matchedAtClinic_readsOnlyThatClinicsNewestCheck() {
        long person = newPerson();
        String card = newCard();
        long elsewhere = staff.verifiedClinic();
        Member otherDesk = staff.active(elsewhere, StaffType.RECEPTIONIST);
        assertThat(service.matchedAtClinic(person, clinic)).isEmpty();

        service.verifyAtClinic(person, card, clinic, receptionist.grantId());
        assertThat(service.matchedAtClinic(person, clinic)).isPresent();
        assertThat(service.matchedAtClinic(person, elsewhere)).isEmpty();

        assertRefused(() -> service.verifyAtClinic(person, newCard(), elsewhere, otherDesk.grantId()),
                DomainError.NATIONAL_ID_MISMATCH);
        assertThat(service.matchedAtClinic(person, clinic)).isPresent();

        service.verifyAtClinic(person, card, clinic, receptionist.grantId());
        service.revoke(person, clinic, admin.grantId());
        assertThat(service.matchedAtClinic(person, clinic)).isEmpty();
    }

    private Map<String, Object> personRow(long person) {
        return jdbc.queryForMap("SELECT national_id_hash, date_of_birth, gender FROM person WHERE id = ?", person);
    }

    private List<String> outcomes(long person) {
        return jdbc.queryForList(
                "SELECT outcome FROM identity_verification WHERE person_id = ? ORDER BY created_at, id",
                String.class, person);
    }
}
