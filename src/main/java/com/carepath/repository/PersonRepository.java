package com.carepath.repository;

import java.time.LocalDate;
import java.util.Optional;

import com.carepath.domain.Person;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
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
}
