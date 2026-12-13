package eg.wmsolutions.hospital.pharmacy;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DrugReturnRepository extends JpaRepository<DrugReturn, UUID> {
    Optional<DrugReturn> findByIdAndHospitalId(UUID id, UUID hospitalId);

    List<DrugReturn> findByHospitalIdAndStatusOrderByRequestedAt(UUID hospitalId, ReturnStatus status);

    List<DrugReturn> findByHospitalIdAndLineIdIn(UUID hospitalId, Collection<UUID> lineIds);
}
