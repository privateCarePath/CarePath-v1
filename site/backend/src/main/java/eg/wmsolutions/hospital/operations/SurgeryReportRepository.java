package eg.wmsolutions.hospital.operations;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SurgeryReportRepository extends JpaRepository<SurgeryReport, UUID> {
    List<SurgeryReport> findByHospitalIdAndSurgeryIdOrderByVersionNoDesc(UUID hospitalId, UUID surgeryId);

    List<SurgeryReport> findByHospitalIdAndSurgeryIdIn(UUID hospitalId, Collection<UUID> surgeryIds);
}
