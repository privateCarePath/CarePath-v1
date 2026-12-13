package eg.wmsolutions.hospital.adt;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.util.UUID;

@Entity
@Table(name = "beds")
public class Bed extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "ward_id", nullable = false)
    private UUID wardId;

    @Column(nullable = false, length = 20)
    private String code;

    @Column(name = "bed_class", nullable = false, length = 20)
    private String bedClass;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private BedStatus status;

    @Version
    private long version;

    protected Bed() {
    }

    public Bed(UUID hospitalId, UUID wardId, String code, String bedClass, BedStatus status) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.wardId = wardId;
        this.code = code;
        this.bedClass = bedClass;
        this.status = status;
    }

    public void setStatus(BedStatus status) {
        this.status = status;
    }

    public UUID getId() { return id; }
    public UUID getWardId() { return wardId; }
    public String getCode() { return code; }
    public String getBedClass() { return bedClass; }
    public BedStatus getStatus() { return status; }
}
