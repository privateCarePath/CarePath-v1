package eg.wmsolutions.hospital.nursing;

import eg.wmsolutions.hospital.tenancy.TenantScopedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "vital_signs")
public class VitalSign extends TenantScopedEntity {
    @Id
    private UUID id;

    @Column(name = "admission_id", nullable = false)
    private UUID admissionId;

    @Column(name = "measured_at", nullable = false)
    private Instant measuredAt;

    @Column(precision = 4, scale = 1)
    private BigDecimal temperature;

    private Integer pulse;

    @Column(name = "resp_rate")
    private Integer respRate;

    @Column(name = "bp_systolic")
    private Integer bpSystolic;

    @Column(name = "bp_diastolic")
    private Integer bpDiastolic;

    private Integer spo2;

    private Integer pain;

    @Column(name = "blood_sugar")
    private Integer bloodSugar;

    @Column(length = 500)
    private String note;

    @Column(name = "recorded_by", nullable = false)
    private UUID recordedBy;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    protected VitalSign() {
    }

    public VitalSign(UUID hospitalId, UUID admissionId, Instant measuredAt, BigDecimal temperature, Integer pulse, Integer respRate,
                     Integer bpSystolic, Integer bpDiastolic, Integer spo2, Integer pain, Integer bloodSugar, String note, UUID recordedBy) {
        this.id = UUID.randomUUID();
        this.hospitalId = hospitalId;
        this.admissionId = admissionId;
        this.measuredAt = measuredAt;
        this.temperature = temperature;
        this.pulse = pulse;
        this.respRate = respRate;
        this.bpSystolic = bpSystolic;
        this.bpDiastolic = bpDiastolic;
        this.spo2 = spo2;
        this.pain = pain;
        this.bloodSugar = bloodSugar;
        this.note = note;
        this.recordedBy = recordedBy;
        this.recordedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public Instant getMeasuredAt() { return measuredAt; }
    public BigDecimal getTemperature() { return temperature; }
    public Integer getPulse() { return pulse; }
    public Integer getRespRate() { return respRate; }
    public Integer getBpSystolic() { return bpSystolic; }
    public Integer getBpDiastolic() { return bpDiastolic; }
    public Integer getSpo2() { return spo2; }
    public Integer getPain() { return pain; }
    public Integer getBloodSugar() { return bloodSugar; }
    public String getNote() { return note; }
    public UUID getRecordedBy() { return recordedBy; }
}
