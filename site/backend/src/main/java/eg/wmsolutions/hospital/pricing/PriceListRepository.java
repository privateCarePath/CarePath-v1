package eg.wmsolutions.hospital.pricing;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PriceListRepository extends JpaRepository<PriceList, UUID> {
    List<PriceList> findByHospitalIdOrderByCashDescNameAsc(UUID hospitalId);

    Optional<PriceList> findByIdAndHospitalId(UUID id, UUID hospitalId);

    Optional<PriceList> findByHospitalIdAndCashTrue(UUID hospitalId);

    boolean existsByHospitalIdAndName(UUID hospitalId, String name);
}
