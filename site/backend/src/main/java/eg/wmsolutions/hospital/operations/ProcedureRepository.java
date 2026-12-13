package eg.wmsolutions.hospital.operations;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcedureRepository extends JpaRepository<Procedure, UUID> {
    List<Procedure> findByHospitalIdAndActiveTrueOrderBySortOrder(UUID hospitalId);

    Optional<Procedure> findByIdAndHospitalId(UUID id, UUID hospitalId);

    List<Procedure> findByHospitalIdAndIdIn(UUID hospitalId, Collection<UUID> ids);
}
