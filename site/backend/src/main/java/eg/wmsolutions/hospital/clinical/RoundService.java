package eg.wmsolutions.hospital.clinical;

import eg.wmsolutions.hospital.adt.Admission;
import eg.wmsolutions.hospital.adt.AdmissionService;
import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.common.NotFoundException;
import eg.wmsolutions.hospital.common.Text;
import eg.wmsolutions.hospital.identity.UserDirectory;
import eg.wmsolutions.hospital.security.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Doctor's round: notes and medication orders for an inpatient. */
@Service
public class RoundService {
    public record NoteView(String id, String note, String plan, String author, Instant createdAt) {
    }

    public record PrescriptionView(String id, String drugId, String drugName, String dose, DrugRoute route, FrequencyCode frequencyCode, String frequency,
                                   Integer durationDays,
                                   String instructions, PrescriptionStatus status, String prescribedBy, Instant prescribedAt,
                                   String stoppedBy, Instant stoppedAt, String stopReason) {
    }

    public record NewPrescription(java.util.UUID drugId, String drugName, String dose, DrugRoute route, FrequencyCode frequencyCode, String frequency,
                                  Integer durationDays, String instructions) {
    }

    private final RoundNoteRepository notes;
    private final PrescriptionRepository prescriptions;
    private final AdmissionService admissions;
    private final UserDirectory userDirectory;
    private final AuditService audit;
    private final eg.wmsolutions.hospital.pharmacy.DrugRepository drugs;

    public RoundService(RoundNoteRepository notes, PrescriptionRepository prescriptions, AdmissionService admissions,
                        UserDirectory userDirectory, AuditService audit, eg.wmsolutions.hospital.pharmacy.DrugRepository drugs) {
        this.notes = notes;
        this.prescriptions = prescriptions;
        this.admissions = admissions;
        this.userDirectory = userDirectory;
        this.audit = audit;
        this.drugs = drugs;
    }

    @Transactional(readOnly = true)
    public List<NoteView> notes(UUID admissionId) {
        UUID h = CurrentUser.require().hospitalId();
        admissions.require(admissionId);
        List<RoundNote> list = notes.findByHospitalIdAndAdmissionIdOrderByCreatedAtDesc(h, admissionId);
        Map<UUID, String> names = userDirectory.names(list.stream().map(RoundNote::getAuthorId).collect(Collectors.toSet()));
        return list.stream().map(n -> new NoteView(n.getId().toString(), n.getNote(), n.getPlan(), names.get(n.getAuthorId()), n.getCreatedAt())).toList();
    }

    @Transactional
    public NoteView addNote(UUID admissionId, String note, String plan, String ip) {
        CurrentUser u = CurrentUser.require();
        Admission a = admissions.requireActive(admissionId);
        RoundNote n = notes.save(new RoundNote(u.hospitalId(), a.getId(), u.userId(), note.strip(), Text.clean(plan)));
        audit.record(u.hospitalId(), u.userId(), "ROUND_NOTE", "admission", admissionId.toString(), ip);
        return new NoteView(n.getId().toString(), n.getNote(), n.getPlan(), userDirectory.names(List.of(u.userId())).get(u.userId()), n.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public List<PrescriptionView> prescriptions(UUID admissionId) {
        UUID h = CurrentUser.require().hospitalId();
        admissions.require(admissionId);
        return views(prescriptions.findByHospitalIdAndAdmissionIdOrderByPrescribedAtDesc(h, admissionId));
    }

    @Transactional
    public PrescriptionView prescribe(UUID admissionId, NewPrescription p, String ip) {
        CurrentUser u = CurrentUser.require();
        Admission a = admissions.requireActive(admissionId);
        eg.wmsolutions.hospital.pharmacy.Drug drug = null;
        if (p.drugId() != null) {
            drug = drugs.findByIdAndHospitalId(p.drugId(), u.hospitalId()).filter(eg.wmsolutions.hospital.pharmacy.Drug::isActive)
                    .orElseThrow(() -> new eg.wmsolutions.hospital.common.FieldException("drugId", "الدوا ده مش في قايمة الصيدلية."));
        } else if (p.drugName() == null || p.drugName().isBlank()) {
            throw new eg.wmsolutions.hospital.common.FieldException("drugName", "اختار الدوا أو اكتب اسمه.");
        }
        String name = drug != null ? drug.label() : p.drugName().strip();
        Prescription rx = new Prescription(u.hospitalId(), a.getId(), name, Text.latinDigits(p.dose().strip()),
                p.route(), p.frequencyCode(), Text.clean(p.frequency()), p.durationDays(), Text.clean(p.instructions()), u.userId());
        if (drug != null) {
            rx.linkDrug(drug.getId());
        }
        Prescription saved = prescriptions.save(rx);
        audit.record(u.hospitalId(), u.userId(), "PRESCRIBED", "prescription", saved.getId().toString(), ip);
        return views(List.of(saved)).get(0);
    }

    @Transactional
    public PrescriptionView stop(UUID prescriptionId, String reason, String ip) {
        CurrentUser u = CurrentUser.require();
        Prescription p = prescriptions.findByIdAndHospitalId(prescriptionId, u.hospitalId()).orElseThrow(NotFoundException::new);
        p.stop(u.userId(), Instant.now(), reason.strip());
        audit.record(u.hospitalId(), u.userId(), "PRESCRIPTION_STOPPED", "prescription", prescriptionId.toString(), ip);
        return views(List.of(p)).get(0);
    }

    /** At discharge: every active medicine stops, with the reason recorded. */
    @Transactional
    public void stopAllActive(UUID admissionId, String reason, UUID by, Instant now) {
        for (Prescription p : prescriptions.findByHospitalIdAndAdmissionIdIn(CurrentUser.require().hospitalId(), List.of(admissionId))) {
            if (p.getStatus() == PrescriptionStatus.ACTIVE) {
                p.stop(by, now, reason);
            }
        }
    }

    /** For nursing: all prescriptions (active and stopped) of these admissions. */
    @Transactional(readOnly = true)
    public List<Prescription> forAdmissions(java.util.Collection<UUID> admissionIds) {
        if (admissionIds.isEmpty()) {
            return List.of();
        }
        return prescriptions.findByHospitalIdAndAdmissionIdIn(CurrentUser.require().hospitalId(), admissionIds);
    }

    @Transactional(readOnly = true)
    public Prescription requirePrescription(UUID id) {
        return prescriptions.findByIdAndHospitalId(id, CurrentUser.require().hospitalId()).orElseThrow(NotFoundException::new);
    }

    private List<PrescriptionView> views(List<Prescription> list) {
        Map<UUID, String> names = userDirectory.names(list.stream().flatMap(p -> Stream.of(p.getPrescribedBy(), p.getStoppedBy()))
                .filter(Objects::nonNull).collect(Collectors.toSet()));
        return list.stream().map(p -> new PrescriptionView(p.getId().toString(), p.getDrugId() == null ? null : p.getDrugId().toString(), p.getDrugName(), p.getDose(), p.getRoute(), p.getFrequencyCode(), p.getFrequency(),
                p.getDurationDays(), p.getInstructions(), p.getStatus(), names.get(p.getPrescribedBy()), p.getPrescribedAt(),
                names.get(p.getStoppedBy()), p.getStoppedAt(), p.getStopReason())).toList();
    }
}
