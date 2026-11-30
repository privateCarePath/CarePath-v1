package com.carepath.repository;

import java.util.Optional;

import com.carepath.domain.Person;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Repository for {@link Person}. A plain {@link JpaRepository}, not a
 * {@code TenantScopedRepository}: a person is not owned by a facility. A person id
 * is never a licence to read anything; clinical records and grants are still read
 * one clinic at a time.
 *
 * <p>Legacy {@code attachNationalId} returns with its caller in A4.
 */
public interface PersonRepository extends JpaRepository<Person, Long> {

    /** The one person holding this national-ID hash; the partial unique index allows at most one. */
    Optional<Person> findByNationalIdHash(String nationalIdHash);
}
