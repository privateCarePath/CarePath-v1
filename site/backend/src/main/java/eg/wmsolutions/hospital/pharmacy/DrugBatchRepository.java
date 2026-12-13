package eg.wmsolutions.hospital.pharmacy;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DrugBatchRepository extends JpaRepository<DrugBatch, UUID> {
    List<DrugBatch> findByHospitalIdAndQuantityGreaterThanOrderByExpiryDate(UUID hospitalId, int min);

    Optional<DrugBatch> findByIdAndHospitalId(UUID id, UUID hospitalId);

    /** Usable batches of a drug, earliest expiry first, locked while units are taken. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from DrugBatch b where b.hospitalId = :h and b.drugId = :d and b.quantity > 0 and b.expiryDate > :today "
            + "order by b.expiryDate, b.receivedAt")
    List<DrugBatch> lockUsable(@Param("h") UUID hospitalId, @Param("d") UUID drugId, @Param("today") LocalDate today);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from DrugBatch b where b.hospitalId = :h and b.id in :ids")
    List<DrugBatch> lockAll(@Param("h") UUID hospitalId, @Param("ids") Collection<UUID> ids);
}
