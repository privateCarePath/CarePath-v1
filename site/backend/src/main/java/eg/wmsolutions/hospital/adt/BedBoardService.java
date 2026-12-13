package eg.wmsolutions.hospital.adt;

import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.common.ConflictException;
import eg.wmsolutions.hospital.common.NotFoundException;
import eg.wmsolutions.hospital.security.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BedBoardService {
    /** Occupant fields are null for beds without a patient. */
    public record BedView(String id, String code, String bedClass, BedStatus status, String admissionId, String patientName,
                          String patientMrn, Instant admittedAt) {
        static BedView of(Bed b, Occupant o) {
            return new BedView(b.getId().toString(), b.getCode(), b.getBedClass(), b.getStatus(),
                    o == null ? null : o.admissionId().toString(), o == null ? null : o.patientName(),
                    o == null ? null : o.patientMrn(), o == null ? null : o.admittedAt());
        }
    }

    public record WardView(String id, String name, String floor, List<BedView> beds) {
    }

    private final WardRepository wards;
    private final BedRepository beds;
    private final AdmissionRepository admissions;
    private final AuditService audit;

    public BedBoardService(WardRepository wards, BedRepository beds, AdmissionRepository admissions, AuditService audit) {
        this.wards = wards;
        this.beds = beds;
        this.admissions = admissions;
        this.audit = audit;
    }

    /** The whole board in three queries: wards, beds, and who is in which bed. */
    @Transactional(readOnly = true)
    public List<WardView> board() {
        UUID hospital = CurrentUser.require().hospitalId();
        Map<UUID, Occupant> byBed = admissions.occupants(hospital).stream()
                .collect(Collectors.toMap(Occupant::bedId, Function.identity(), (x, y) -> x));
        Map<UUID, List<BedView>> byWard = beds.findByHospitalIdOrderByCode(hospital).stream()
                .collect(Collectors.groupingBy(Bed::getWardId,
                        Collectors.mapping(b -> BedView.of(b, byBed.get(b.getId())), Collectors.toList())));
        return wards.findByHospitalIdOrderByName(hospital).stream()
                .map(w -> new WardView(w.getId().toString(), w.getName(), w.getFloor(), byWard.getOrDefault(w.getId(), List.of())))
                .toList();
    }

    /** Housekeeping states only. OCCUPIED is set and cleared by admission, transfer and discharge. */
    @Transactional
    public BedView setStatus(UUID bedId, BedStatus status, String ip) {
        CurrentUser u = CurrentUser.require();
        if (status == BedStatus.OCCUPIED) {
            throw new IllegalArgumentException("OCCUPIED is set by admission");
        }
        Bed bed = beds.lockByIdAndHospitalId(bedId, u.hospitalId()).orElseThrow(NotFoundException::new);
        if (bed.getStatus() == BedStatus.OCCUPIED) {
            throw new ConflictException("BED_OCCUPIED", "السرير ده عليه مريض. استخدم النقل أو الخروج الأول.");
        }
        bed.setStatus(status);
        audit.record(u.hospitalId(), u.userId(), "BED_STATUS", "bed", bedId.toString(), ip);
        return BedView.of(bed, null);
    }
}
