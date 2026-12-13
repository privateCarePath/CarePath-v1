package eg.wmsolutions.hospital.nursing;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DietOrderRepository extends JpaRepository<DietOrder, UUID> {
    List<DietOrder> findByHospitalIdAndAdmissionIdOrderByOrderedAtDesc(UUID hospitalId, UUID admissionId);

    List<DietOrder> findByHospitalIdAndAdmissionIdInOrderByOrderedAtDesc(UUID hospitalId, Collection<UUID> admissionIds);
}
