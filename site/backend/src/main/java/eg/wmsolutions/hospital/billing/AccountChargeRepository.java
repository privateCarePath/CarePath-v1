package eg.wmsolutions.hospital.billing;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountChargeRepository extends JpaRepository<AccountCharge, UUID> {
    Optional<AccountCharge> findByIdAndHospitalId(UUID id, UUID hospitalId);

    List<AccountCharge> findByHospitalIdAndAdmissionIdInOrderByChargedAt(UUID hospitalId, Collection<UUID> admissionIds);

    boolean existsByHospitalIdAndKindAndSourceId(UUID hospitalId, ChargeKind kind, UUID sourceId);

    boolean existsByHospitalIdAndAdmissionIdAndKind(UUID hospitalId, UUID admissionId, ChargeKind kind);
}
