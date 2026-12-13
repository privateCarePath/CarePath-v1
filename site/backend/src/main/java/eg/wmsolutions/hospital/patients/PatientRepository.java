package eg.wmsolutions.hospital.patients;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PatientRepository extends JpaRepository<Patient, UUID> {
    Optional<Patient> findByIdAndHospitalId(UUID id, UUID hospitalId);

    List<Patient> findByHospitalIdAndIdIn(UUID hospitalId, Collection<UUID> ids);

    Optional<Patient> findByHospitalIdAndNationalId(UUID hospitalId, String nationalId);

    /** Name contains the text, or file number / phone / national id equals it exactly. */
    @Query("select p from Patient p where p.hospitalId = :h and ("
            + "lower(p.fullName) like lower(concat('%', :like, '%')) escape '!' "
            + "or p.mrn = :exact or p.phone = :exact or p.nationalId = :exact)")
    Page<Patient> search(@Param("h") UUID hospitalId, @Param("like") String like, @Param("exact") String exact, Pageable pageable);
}
