package eg.wmsolutions.hospital.pricing;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PriceListVersionRepository extends JpaRepository<PriceListVersion, UUID> {
    Optional<PriceListVersion> findByIdAndHospitalId(UUID id, UUID hospitalId);

    List<PriceListVersion> findByHospitalIdAndPriceListIdOrderByVersionNoDesc(UUID hospitalId, UUID priceListId);
}
