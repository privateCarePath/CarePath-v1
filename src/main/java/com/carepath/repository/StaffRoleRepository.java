package com.carepath.repository;

import java.util.List;
import java.util.Optional;

import com.carepath.domain.StaffRole;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Staff grants. Not tenant-scoped, because A2 reads a person's grants across
 * clinics. In exchange every method names a clinic or a person (TEN-R8), and
 * {@code StaffRoleRepositoryScopeTest} enforces that over every public method.
 *
 * <p>Extends Spring Data's bare {@link Repository} rather than
 * {@code JpaRepository} (R1), so it inherits no unscoped {@code findAll()},
 * {@code findById()} or {@code count()}.
 */
public interface StaffRoleRepository extends Repository<StaffRole, Long> {

    StaffRole save(StaffRole role);

    @Query("select r from StaffRole r where r.id = :id and r.clinicId = :clinicId")
    Optional<StaffRole> findByIdAndClinicId(@Param("id") Long id, @Param("clinicId") Long clinicId);

    @Query("select r from StaffRole r where r.personId = :personId order by r.clinicId, r.id")
    List<StaffRole> findByPersonId(@Param("personId") Long personId);

    @Query("select r from StaffRole r where r.clinicId = :clinicId and r.status = :status "
            + "order by r.createdAt, r.id")
    List<StaffRole> findByClinicAndStatusLimited(@Param("clinicId") Long clinicId,
                                                 @Param("status") String status,
                                                 Pageable limit);
}
