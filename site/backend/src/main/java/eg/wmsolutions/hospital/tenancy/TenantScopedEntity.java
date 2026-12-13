package eg.wmsolutions.hospital.tenancy;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import java.util.UUID;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.ParamDef;

/**
 * Every hospital-owned row carries hospital_id. Queries are scoped by it explicitly (findByIdAndHospitalId),
 * and the Hibernate "tenant" filter adds the same condition as a second guard.
 */
@MappedSuperclass
@FilterDef(name = TenantScopedEntity.FILTER, parameters = @ParamDef(name = "hospitalId", type = UUID.class))
@Filter(name = TenantScopedEntity.FILTER, condition = "hospital_id = :hospitalId")
public abstract class TenantScopedEntity {
    public static final String FILTER = "tenant";

    @Column(name = "hospital_id", nullable = false, updatable = false)
    protected UUID hospitalId;

    public UUID getHospitalId() {
        return hospitalId;
    }
}
