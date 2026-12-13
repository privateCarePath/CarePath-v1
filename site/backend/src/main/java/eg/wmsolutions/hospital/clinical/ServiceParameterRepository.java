package eg.wmsolutions.hospital.clinical;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ServiceParameterRepository extends JpaRepository<ServiceParameter, UUID> {
    List<ServiceParameter> findByHospitalIdAndServiceIdInOrderBySortOrder(UUID hospitalId, Collection<UUID> serviceIds);
}
