package eg.wmsolutions.hospital.adt;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BedTransferRepository extends JpaRepository<BedTransfer, UUID> {
    List<BedTransfer> findByHospitalIdAndAdmissionIdOrderByTransferredAt(UUID hospitalId, UUID admissionId);

    List<BedTransfer> findByHospitalIdAndAdmissionIdInOrderByTransferredAt(UUID hospitalId, java.util.Collection<UUID> admissionIds);
}
