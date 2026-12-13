package eg.wmsolutions.hospital.operations;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OperatingRoomRepository extends JpaRepository<OperatingRoom, UUID> {
    List<OperatingRoom> findByHospitalIdOrderBySortOrder(UUID hospitalId);

    Optional<OperatingRoom> findByIdAndHospitalId(UUID id, UUID hospitalId);

    /** Bookings for one room are made one at a time, so two people can't take the same slot. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from OperatingRoom r where r.id = :id and r.hospitalId = :h")
    Optional<OperatingRoom> lockByIdAndHospitalId(@Param("id") UUID id, @Param("h") UUID hospitalId);
}
