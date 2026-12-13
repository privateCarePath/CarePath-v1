package eg.wmsolutions.hospital.nursing;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DoseRecordRepository extends JpaRepository<DoseRecord, UUID> {
    Optional<DoseRecord> findByIdAndHospitalId(UUID id, UUID hospitalId);

    boolean existsByHospitalIdAndPrescriptionIdAndScheduledAtAndStatusNot(UUID hospitalId, UUID prescriptionId, Instant scheduledAt,
                                                                          DoseStatus status);

    List<DoseRecord> findByHospitalIdAndPrescriptionIdInAndScheduledAtGreaterThanEqualAndScheduledAtLessThanAndStatusNot(
            UUID hospitalId, Collection<UUID> prescriptionIds, Instant from, Instant to, DoseStatus status);
}
