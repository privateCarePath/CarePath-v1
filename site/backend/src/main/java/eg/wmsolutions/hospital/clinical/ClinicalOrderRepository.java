package eg.wmsolutions.hospital.clinical;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClinicalOrderRepository extends JpaRepository<ClinicalOrder, UUID> {
    Optional<ClinicalOrder> findByIdAndHospitalId(UUID id, UUID hospitalId);

    List<ClinicalOrder> findByHospitalIdAndRequestKey(UUID hospitalId, String requestKey);

    long countByHospitalIdAndAdmissionIdAndStatusIn(UUID hospitalId, UUID admissionId, Collection<OrderStatus> statuses);

    List<ClinicalOrder> findByHospitalIdAndAdmissionIdOrderByOrderedAtDesc(UUID hospitalId, UUID admissionId);

    Page<ClinicalOrder> findByHospitalIdAndCategoryAndStatusIn(UUID hospitalId, ServiceCategory category,
                                                               Collection<OrderStatus> statuses, Pageable pageable);

    Page<ClinicalOrder> findByHospitalIdAndStatusAndAcknowledgedAtIsNull(UUID hospitalId, OrderStatus status, Pageable pageable);
}
