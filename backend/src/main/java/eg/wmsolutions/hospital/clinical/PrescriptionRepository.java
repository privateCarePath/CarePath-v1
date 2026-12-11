package eg.wmsolutions.hospital.clinical;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PrescriptionRepository extends JpaRepository<Prescription, UUID> {
    Optional<Prescription> findByIdAndHospitalId(UUID id, UUID hospitalId);

    List<Prescription> findByHospitalIdAndAdmissionIdOrderByPrescribedAtDesc(UUID hospitalId, UUID admissionId);

    List<Prescription> findByHospitalIdAndAdmissionIdIn(UUID hospitalId, java.util.Collection<UUID> admissionIds);
}
