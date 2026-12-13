package eg.wmsolutions.hospital.pharmacy;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DispenseLineRepository extends JpaRepository<DispenseLine, UUID> {
    List<DispenseLine> findByHospitalIdAndRequestIdIn(UUID hospitalId, Collection<UUID> requestIds);

    Optional<DispenseLine> findByIdAndHospitalId(UUID id, UUID hospitalId);

    List<DispenseLine> findByHospitalIdAndIdIn(UUID hospitalId, Collection<UUID> ids);
}
