package eg.wmsolutions.hospital.billing;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountDiscountRepository extends JpaRepository<AccountDiscount, UUID> {
    Optional<AccountDiscount> findByIdAndHospitalId(UUID id, UUID hospitalId);

    List<AccountDiscount> findByHospitalIdAndAdmissionIdInOrderByRequestedAt(UUID hospitalId, Collection<UUID> admissionIds);

    List<AccountDiscount> findByHospitalIdAndStatusOrderByRequestedAt(UUID hospitalId, DiscountStatus status);
}
