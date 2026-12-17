package com.carepath.repository;

import java.time.LocalDate;
import java.util.Optional;

import com.carepath.domain.Person;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for {@link Person}. A plain {@link JpaRepository}, not a
 * {@code TenantScopedRepository}: a person is not owned by a facility. A person id
 * is never a licence to read anything; clinical records and grants are still read
 * one clinic at a time.
 */
public interface PersonRepository extends JpaRepository<Person, Long> {

    /** The one person holding this national-ID hash; the partial unique index allows at most one. */
    Optional<Person> findByNationalIdHash(String nationalIdHash);

    /**
     * Gives a person their national-ID fingerprint and what the number says about
     * them, once (D17). Only a person with no fingerprint is changed, so a second
     * desk checking the same person at the same moment changes nothing.
     *
     * @return 1, or 0 if the person already had a fingerprint
     * @throws org.springframework.dao.DataIntegrityViolationException if another
     *         person holds this fingerprint ({@code ux_person_national_id_hash})
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Person p set p.nationalIdHash = :hash, p.dateOfBirth = :dob, p.gender = :gender "
            + "where p.id = :id and p.nationalIdHash is null")
    int attachNationalId(@Param("id") Long id, @Param("hash") String hash, @Param("dob") LocalDate dob,
                         @Param("gender") String gender);

    /**
     * Inserts the person a national-ID fingerprint names unless one already exists;
     * 0 rows when it did. Native, for {@code ON CONFLICT}: a concurrent first sighting
     * waits for the other insert instead of failing the transaction.
     */
    @Modifying
    @NativeQuery("""
            INSERT INTO person (national_id_hash, full_name, date_of_birth, gender, phone)
            VALUES (:hash, :fullName, :dateOfBirth, :gender, :phone)
            ON CONFLICT (national_id_hash) WHERE national_id_hash IS NOT NULL DO NOTHING""")
    int insertIfAbsent(@Param("hash") String hash, @Param("fullName") String fullName,
                       @Param("dateOfBirth") LocalDate dateOfBirth, @Param("gender") String gender,
                       @Param("phone") String phone);
}
