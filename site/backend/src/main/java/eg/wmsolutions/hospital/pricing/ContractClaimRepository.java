package eg.wmsolutions.hospital.pricing;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ContractClaimRepository extends JpaRepository<ContractClaim, UUID> {
    Optional<ContractClaim> findByIdAndHospitalId(UUID id, UUID hospitalId);

    boolean existsByHospitalIdAndAdmissionId(UUID hospitalId, UUID admissionId);

    List<ContractClaim> findByHospitalIdOrderByCreatedAtDesc(UUID hospitalId);
}
