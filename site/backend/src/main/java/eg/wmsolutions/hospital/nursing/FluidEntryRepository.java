package eg.wmsolutions.hospital.nursing;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FluidEntryRepository extends JpaRepository<FluidEntry, UUID> {
    List<FluidEntry> findByHospitalIdAndAdmissionIdAndMeasuredAtGreaterThanEqualAndMeasuredAtLessThanOrderByMeasuredAt(
            UUID hospitalId, UUID admissionId, Instant from, Instant to);
}
