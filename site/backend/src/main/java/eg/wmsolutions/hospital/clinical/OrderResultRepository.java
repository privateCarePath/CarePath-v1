package eg.wmsolutions.hospital.clinical;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderResultRepository extends JpaRepository<OrderResult, UUID> {
    List<OrderResult> findByHospitalIdAndOrderIdInOrderBySortOrder(UUID hospitalId, Collection<UUID> orderIds);

    @Modifying
    @Query("delete from OrderResult r where r.orderId = :order")
    int deleteForOrder(@Param("order") UUID orderId);
}
