package eg.wmsolutions.hospital.operations;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SurgeryRepository extends JpaRepository<Surgery, UUID> {
    Optional<Surgery> findByIdAndHospitalId(UUID id, UUID hospitalId);

    Optional<Surgery> findByHospitalIdAndRequestKey(UUID hospitalId, String requestKey);

    List<Surgery> findByHospitalIdAndRoomIdAndStatusInAndStartsAtLessThanAndEndsAtGreaterThan(UUID hospitalId, UUID roomId,
            Collection<SurgeryStatus> statuses, Instant to, Instant from);

    List<Surgery> findByHospitalIdAndAdmissionIdAndStatusInAndStartsAtLessThanAndEndsAtGreaterThan(UUID hospitalId, UUID admissionId,
            Collection<SurgeryStatus> statuses, Instant to, Instant from);

    List<Surgery> findByHospitalIdAndStatusInAndStartsAtGreaterThanEqualAndStartsAtLessThanOrderByStartsAt(UUID hospitalId,
            Collection<SurgeryStatus> statuses, Instant from, Instant to);

    List<Surgery> findByHospitalIdAndStatusAndPostponedAtGreaterThanEqualOrderByPostponedAtDesc(UUID hospitalId, SurgeryStatus status,
            Instant since);

    List<Surgery> findByHospitalIdAndIdIn(UUID hospitalId, Collection<UUID> ids);

    long countByHospitalIdAndAdmissionIdAndStatusIn(UUID hospitalId, UUID admissionId, Collection<SurgeryStatus> statuses);

    boolean existsByHospitalIdAndRoomIdAndStatus(UUID hospitalId, UUID roomId, SurgeryStatus status);
}
