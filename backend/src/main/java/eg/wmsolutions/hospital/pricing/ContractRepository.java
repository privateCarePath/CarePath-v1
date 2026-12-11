package eg.wmsolutions.hospital.pricing;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ContractRepository extends JpaRepository<Contract, UUID> {
    List<Contract> findByHospitalIdOrderByName(UUID hospitalId);

    Optional<Contract> findByIdAndHospitalId(UUID id, UUID hospitalId);

    boolean existsByHospitalIdAndName(UUID hospitalId, String name);
}
