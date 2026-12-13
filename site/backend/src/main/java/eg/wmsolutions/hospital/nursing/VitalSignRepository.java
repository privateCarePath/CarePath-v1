package eg.wmsolutions.hospital.nursing;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VitalSignRepository extends JpaRepository<VitalSign, UUID> {
    List<VitalSign> findTop50ByHospitalIdAndAdmissionIdOrderByMeasuredAtDesc(UUID hospitalId, UUID admissionId);
}
