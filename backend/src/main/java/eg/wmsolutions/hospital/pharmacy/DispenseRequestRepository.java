package eg.wmsolutions.hospital.pharmacy;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DispenseRequestRepository extends JpaRepository<DispenseRequest, UUID> {
    Optional<DispenseRequest> findByIdAndHospitalId(UUID id, UUID hospitalId);

    Optional<DispenseRequest> findByHospitalIdAndRequestKey(UUID hospitalId, String requestKey);

    boolean existsByHospitalIdAndAdmissionIdAndStatus(UUID hospitalId, UUID admissionId, RequestStatus status);

    List<DispenseRequest> findByHospitalIdAndAdmissionIdAndStatus(UUID hospitalId, UUID admissionId, RequestStatus status);

    List<DispenseRequest> findByHospitalIdAndStatusOrderByRequestedAt(UUID hospitalId, RequestStatus status);

    List<DispenseRequest> findByHospitalIdAndStatusInAndRequestedAtGreaterThanEqualOrderByRequestedAtDesc(UUID hospitalId,
            Collection<RequestStatus> statuses, Instant since);

    List<DispenseRequest> findByHospitalIdAndAdmissionIdAndStatusOrderByDispensedAtDesc(UUID hospitalId, UUID admissionId, RequestStatus status);
}
