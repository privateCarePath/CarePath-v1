package eg.wmsolutions.hospital.billing;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {
    Optional<Payment> findByIdAndHospitalId(UUID id, UUID hospitalId);

    Optional<Payment> findByHospitalIdAndRequestKey(UUID hospitalId, String requestKey);

    List<Payment> findByHospitalIdAndAdmissionIdInOrderByReceivedAt(UUID hospitalId, Collection<UUID> admissionIds);

    List<Payment> findByHospitalIdAndReceivedAtGreaterThanEqualAndReceivedAtLessThanOrderByReceivedAt(UUID hospitalId, Instant from, Instant to);
}
