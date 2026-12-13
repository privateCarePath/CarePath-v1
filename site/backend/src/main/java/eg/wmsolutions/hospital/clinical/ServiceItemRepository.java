package eg.wmsolutions.hospital.clinical;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ServiceItemRepository extends JpaRepository<ServiceItem, UUID> {
    List<ServiceItem> findByHospitalIdAndActiveTrueOrderBySortOrder(UUID hospitalId);

    List<ServiceItem> findByHospitalIdAndIdIn(UUID hospitalId, Collection<UUID> ids);

    Optional<ServiceItem> findByHospitalIdAndCode(UUID hospitalId, String code);
}
