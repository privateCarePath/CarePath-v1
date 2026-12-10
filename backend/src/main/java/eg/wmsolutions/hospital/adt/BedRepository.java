package eg.wmsolutions.hospital.adt;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BedRepository extends JpaRepository<Bed, UUID> {
    List<Bed> findByHospitalIdOrderByCode(UUID hospitalId);

    Optional<Bed> findByIdAndHospitalId(UUID id, UUID hospitalId);

    List<Bed> findByHospitalIdAndIdIn(UUID hospitalId, Collection<UUID> ids);

    /** Row lock for the rest of the transaction: two desks cannot put two patients in one bed. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Bed b where b.id = :id and b.hospitalId = :h")
    Optional<Bed> lockByIdAndHospitalId(@Param("id") UUID id, @Param("h") UUID hospitalId);
}
