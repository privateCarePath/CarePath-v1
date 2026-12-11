package eg.wmsolutions.hospital.discharge;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DischargeOrderRepository extends JpaRepository<DischargeOrder, UUID> {
    Optional<DischargeOrder> findByHospitalIdAndAdmissionId(UUID hospitalId, UUID admissionId);

    List<DischargeOrder> findByHospitalIdAndAdmissionIdIn(UUID hospitalId, Collection<UUID> admissionIds);
}
