package eg.wmsolutions.hospital.adt;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AdmissionRequestRepository extends JpaRepository<AdmissionRequest, UUID> {
    Optional<AdmissionRequest> findByIdAndHospitalId(UUID id, UUID hospitalId);

    boolean existsByHospitalIdAndPatientIdAndStatus(UUID hospitalId, UUID patientId, AdmissionRequestStatus status);

    Page<AdmissionRequest> findByHospitalIdAndStatus(UUID hospitalId, AdmissionRequestStatus status, Pageable pageable);
}
