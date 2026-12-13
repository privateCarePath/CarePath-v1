package eg.wmsolutions.hospital.adt;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "wards")
public class Ward extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(length = 50)
    private String floor;

    protected Ward() {
    }

    public Ward(UUID hospitalId, String name, String floor) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.name = name;
        this.floor = floor;
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getFloor() { return floor; }
}
