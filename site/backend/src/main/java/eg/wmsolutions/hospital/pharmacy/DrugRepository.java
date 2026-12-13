package eg.wmsolutions.hospital.pharmacy;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DrugRepository extends JpaRepository<Drug, UUID> {
    List<Drug> findByHospitalIdAndActiveTrueOrderBySortOrder(UUID hospitalId);

    Optional<Drug> findByIdAndHospitalId(UUID id, UUID hospitalId);

    List<Drug> findByHospitalIdAndIdIn(UUID hospitalId, Collection<UUID> ids);
}
