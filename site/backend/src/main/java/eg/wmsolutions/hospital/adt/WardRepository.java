package eg.wmsolutions.hospital.adt;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WardRepository extends JpaRepository<Ward, UUID> {
    List<Ward> findByHospitalIdOrderByName(UUID hospitalId);

    List<Ward> findByHospitalIdAndIdIn(UUID hospitalId, Collection<UUID> ids);
}
