package eg.wmsolutions.hospital.adt;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AdmissionRepository extends JpaRepository<Admission, UUID> {
    Optional<Admission> findByIdAndHospitalId(UUID id, UUID hospitalId);

    Optional<Admission> findByHospitalIdAndRequestKey(UUID hospitalId, String requestKey);

    List<Admission> findByHospitalIdAndIdIn(UUID hospitalId, java.util.Collection<UUID> ids);

    boolean existsByHospitalIdAndPatientIdAndStatus(UUID hospitalId, UUID patientId, AdmissionStatus status);

    Page<Admission> findByHospitalIdAndStatus(UUID hospitalId, AdmissionStatus status, Pageable pageable);

    @Query("select a from Admission a where a.hospitalId = :h and (a.status = eg.wmsolutions.hospital.adt.AdmissionStatus.ACTIVE "
            + "or (a.status = eg.wmsolutions.hospital.adt.AdmissionStatus.DISCHARGED and a.endedAt > :since)) order by a.admittedAt desc")
    List<Admission> billable(@Param("h") UUID hospitalId, @Param("since") java.time.Instant since);

    @Query("select a from Admission a, Bed b where b.id = a.bedId and a.hospitalId = :h and b.wardId = :w "
            + "and a.status = eg.wmsolutions.hospital.adt.AdmissionStatus.ACTIVE")
    List<Admission> activeInWard(@Param("h") UUID hospitalId, @Param("w") UUID wardId);

    @Query("select new eg.wmsolutions.hospital.adt.Occupant(a.bedId, a.id, p.fullName, p.mrn, a.admittedAt) "
            + "from Admission a, Patient p "
            + "where p.id = a.patientId and a.hospitalId = :h and a.status = eg.wmsolutions.hospital.adt.AdmissionStatus.ACTIVE")
    List<Occupant> occupants(@Param("h") UUID hospitalId);
}
