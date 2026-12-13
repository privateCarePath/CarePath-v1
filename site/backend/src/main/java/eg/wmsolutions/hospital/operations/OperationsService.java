package eg.wmsolutions.hospital.operations;

import eg.wmsolutions.hospital.adt.Admission;
import eg.wmsolutions.hospital.adt.AdmissionService;
import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.billing.BillingService;
import eg.wmsolutions.hospital.billing.ChargeKind;
import eg.wmsolutions.hospital.common.ConflictException;
import eg.wmsolutions.hospital.common.FieldException;
import eg.wmsolutions.hospital.common.HospitalClock;
import eg.wmsolutions.hospital.common.NotFoundException;
import eg.wmsolutions.hospital.common.Text;
import eg.wmsolutions.hospital.identity.HospitalCreatedEvent;
import eg.wmsolutions.hospital.identity.UserDirectory;
import eg.wmsolutions.hospital.pricing.ItemType;
import eg.wmsolutions.hospital.security.CurrentUser;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Operating theatre: rooms, booking without clashes, start / finish, postponing, signed reports. */
@Service
public class OperationsService {
    public record RoomView(String id, String name) {
    }

    public record ProcedureView(String id, String code, String nameAr, int defaultMinutes) {
    }

    public record ReportView(String id, int versionNo, String preDiagnosis, String postDiagnosis, String steps, String complications,
                             String signedBy, Instant signedAt) {
    }

    public record SurgeryView(String id, String admissionId, String admissionNo, String patientName, String patientMrn, String bedCode,
                              String wardName, ProcedureView procedure, RoomView room, String surgeon, String anesthetist, Instant startsAt,
                              Instant endsAt, SurgeryStatus status, boolean surgeryConsent, boolean anesthesiaConsent, String bookedBy,
                              Instant startedAt, Instant finishedAt, String postponeReason, String postponedBy, Instant postponedAt,
                              Instant rescheduledTo, boolean hasReport) {
    }

    public record SurgeryDetail(SurgeryView surgery, List<ReportView> reports) {
    }

    public record BookCommand(UUID admissionId, UUID procedureId, UUID roomId, String surgeon, String anesthetist, LocalDateTime startsAt,
                              int minutes, boolean surgeryConsent, boolean anesthesiaConsent) {
    }

    public record ReportInput(String preDiagnosis, String postDiagnosis, String steps, String complications) {
    }

    /** Bookings that hold their room's time. */
    static final Set<SurgeryStatus> HOLDS_TIME = EnumSet.of(SurgeryStatus.SCHEDULED, SurgeryStatus.IN_PROGRESS, SurgeryStatus.DONE);
    static final Set<SurgeryStatus> OPEN = EnumSet.of(SurgeryStatus.SCHEDULED, SurgeryStatus.IN_PROGRESS);
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm").withZone(HospitalClock.ZONE);

    private final OperatingRoomRepository rooms;
    private final ProcedureRepository procedures;
    private final SurgeryRepository surgeries;
    private final SurgeryReportRepository reports;
    private final AdmissionService admissions;
    private final BillingService billing;
    private final UserDirectory userDirectory;
    private final AuditService audit;
    private final JdbcTemplate jdbc;

    public OperationsService(OperatingRoomRepository rooms, ProcedureRepository procedures, SurgeryRepository surgeries,
                             SurgeryReportRepository reports, AdmissionService admissions, BillingService billing, UserDirectory userDirectory,
                             AuditService audit, JdbcTemplate jdbc) {
        this.rooms = rooms;
        this.procedures = procedures;
        this.surgeries = surgeries;
        this.reports = reports;
        this.admissions = admissions;
        this.billing = billing;
        this.userDirectory = userDirectory;
        this.audit = audit;
        this.jdbc = jdbc;
    }

    /** Two rooms and the default procedure list; the cash price list copies the procedure prices afterwards (Order 3). */
    @EventListener
    @Order(1)
    public void onHospitalCreated(HospitalCreatedEvent e) {
        jdbc.update("insert into operating_rooms (id, hospital_id, name, active, sort_order) values (gen_random_uuid(), ?, 'عمليات 1', true, 1), "
                + "(gen_random_uuid(), ?, 'عمليات 2', true, 2)", e.hospitalId(), e.hospitalId());
        jdbc.update("insert into procedures (id, hospital_id, code, name_ar, default_minutes, price, active, sort_order) "
                + "select gen_random_uuid(), ?, code, name_ar, default_minutes, price, true, sort_order from default_procedures", e.hospitalId());
    }

    @Transactional(readOnly = true)
    public List<RoomView> rooms() {
        return rooms.findByHospitalIdOrderBySortOrder(CurrentUser.require().hospitalId()).stream().filter(OperatingRoom::isActive)
                .map(r -> new RoomView(r.getId().toString(), r.getName())).toList();
    }

    @Transactional(readOnly = true)
    public List<ProcedureView> procedures() {
        return procedures.findByHospitalIdAndActiveTrueOrderBySortOrder(CurrentUser.require().hospitalId()).stream().map(OperationsService::view).toList();
    }

    private static ProcedureView view(Procedure p) {
        return p == null ? null : new ProcedureView(p.getId().toString(), p.getCode(), p.getNameAr(), p.getDefaultMinutes());
    }

    // ---------- reading ----------

    /** One Cairo day's schedule, by start time. Postponed bookings are listed separately. */
    @Transactional(readOnly = true)
    public List<SurgeryView> day(LocalDate date) {
        UUID h = CurrentUser.require().hospitalId();
        LocalDate d = date == null ? LocalDate.now(HospitalClock.ZONE) : date;
        return views(surgeries.findByHospitalIdAndStatusInAndStartsAtGreaterThanEqualAndStartsAtLessThanOrderByStartsAt(h, HOLDS_TIME,
                d.atStartOfDay(HospitalClock.ZONE).toInstant(), d.plusDays(1).atStartOfDay(HospitalClock.ZONE).toInstant()));
    }

    /** Postponed in the last 30 days, newest first, with the new time when one was booked. */
    @Transactional(readOnly = true)
    public List<SurgeryView> postponed() {
        UUID h = CurrentUser.require().hospitalId();
        return views(surgeries.findByHospitalIdAndStatusAndPostponedAtGreaterThanEqualOrderByPostponedAtDesc(h, SurgeryStatus.POSTPONED,
                Instant.now().minus(Duration.ofDays(30))));
    }

    @Transactional(readOnly = true)
    public SurgeryDetail detail(UUID id) {
        UUID h = CurrentUser.require().hospitalId();
        Surgery s = require(id);
        List<SurgeryReport> rs = reports.findByHospitalIdAndSurgeryIdOrderByVersionNoDesc(h, s.getId());
        Map<UUID, String> names = userDirectory.names(rs.stream().map(SurgeryReport::getSignedBy).collect(Collectors.toSet()));
        return new SurgeryDetail(views(List.of(s)).get(0), rs.stream().map(r -> new ReportView(r.getId().toString(), r.getVersionNo(),
                r.getPreDiagnosis(), r.getPostDiagnosis(), r.getSteps(), r.getComplications(), names.get(r.getSignedBy()), r.getSignedAt())).toList());
    }

    /** Booked or running operations of an admission (the discharge checklist). */
    @Transactional(readOnly = true)
    public long openCount(UUID admissionId) {
        return surgeries.countByHospitalIdAndAdmissionIdAndStatusIn(CurrentUser.require().hospitalId(), admissionId, OPEN);
    }

    private Surgery require(UUID id) {
        return surgeries.findByIdAndHospitalId(id, CurrentUser.require().hospitalId()).orElseThrow(NotFoundException::new);
    }

    private List<SurgeryView> views(List<Surgery> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        UUID h = CurrentUser.require().hospitalId();
        Map<UUID, AdmissionService.AdmissionView> adm = admissions.viewsByIds(list.stream().map(Surgery::getAdmissionId).collect(Collectors.toSet()));
        Map<UUID, Procedure> procs = procedures.findByHospitalIdAndIdIn(h, list.stream().map(Surgery::getProcedureId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(Procedure::getId, Function.identity()));
        Map<UUID, OperatingRoom> rms = rooms.findByHospitalIdOrderBySortOrder(h).stream().collect(Collectors.toMap(OperatingRoom::getId, Function.identity()));
        Set<UUID> nextIds = list.stream().map(Surgery::getRescheduledTo).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, Instant> nextAt = nextIds.isEmpty() ? Map.of() : surgeries.findByHospitalIdAndIdIn(h, nextIds).stream()
                .collect(Collectors.toMap(Surgery::getId, Surgery::getStartsAt));
        Set<UUID> withReport = reports.findByHospitalIdAndSurgeryIdIn(h, list.stream().map(Surgery::getId).toList()).stream()
                .map(SurgeryReport::getSurgeryId).collect(Collectors.toCollection(HashSet::new));
        Map<UUID, String> names = userDirectory.names(list.stream().flatMap(s -> Stream.of(s.getBookedBy(), s.getPostponedBy()))
                .filter(Objects::nonNull).collect(Collectors.toSet()));
        List<SurgeryView> out = new ArrayList<>();
        for (Surgery s : list) {
            AdmissionService.AdmissionView a = adm.get(s.getAdmissionId());
            OperatingRoom r = rms.get(s.getRoomId());
            out.add(new SurgeryView(s.getId().toString(), s.getAdmissionId().toString(), a == null ? null : a.admissionNo(),
                    a == null || a.patient() == null ? null : a.patient().fullName(), a == null || a.patient() == null ? null : a.patient().mrn(),
                    a == null || a.bed() == null ? null : a.bed().code(), a == null || a.bed() == null ? null : a.bed().wardName(),
                    view(procs.get(s.getProcedureId())), r == null ? null : new RoomView(r.getId().toString(), r.getName()), s.getSurgeon(),
                    s.getAnesthetist(), s.getStartsAt(), s.getEndsAt(), s.getStatus(), s.isSurgeryConsent(), s.isAnesthesiaConsent(),
                    names.get(s.getBookedBy()), s.getStartedAt(), s.getFinishedAt(), s.getPostponeReason(),
                    s.getPostponedBy() == null ? null : names.get(s.getPostponedBy()), s.getPostponedAt(),
                    s.getRescheduledTo() == null ? null : nextAt.get(s.getRescheduledTo()), withReport.contains(s.getId())));
        }
        return out;
    }

    // ---------- booking ----------

    /** Books a slot: the room and the patient must both be free for the whole time. The same Idempotency-Key returns the same booking. */
    @Transactional
    public SurgeryView book(BookCommand c, String requestKey, String ip) {
        CurrentUser u = CurrentUser.require();
        UUID h = u.hospitalId();
        if (requestKey != null) {
            var earlier = surgeries.findByHospitalIdAndRequestKey(h, requestKey);
            if (earlier.isPresent()) {
                return views(List.of(earlier.get())).get(0);
            }
        }
        Admission a = admissions.requireActive(c.admissionId());
        Surgery s = place(h, a.getId(), c.procedureId(), c.roomId(), c.surgeon().strip(), Text.clean(c.anesthetist()), c.startsAt(), c.minutes(),
                c.surgeryConsent(), c.anesthesiaConsent(), u.userId(), requestKey, Instant.now());
        audit.record(h, u.userId(), "SURGERY_BOOKED", "surgery", s.getId().toString(), ip);
        return views(List.of(s)).get(0);
    }

    private Surgery place(UUID h, UUID admissionId, UUID procedureId, UUID roomId, String surgeon, String anesthetist, LocalDateTime localStart,
                          int minutes, boolean surgeryConsent, boolean anesthesiaConsent, UUID by, String requestKey, Instant now) {
        procedures.findByIdAndHospitalId(procedureId, h).filter(Procedure::isActive)
                .orElseThrow(() -> new FieldException("procedureId", "اختار العملية من القايمة."));
        OperatingRoom room = rooms.lockByIdAndHospitalId(roomId, h).filter(OperatingRoom::isActive)
                .orElseThrow(() -> new FieldException("roomId", "اختار غرفة العمليات."));
        if (minutes < 15 || minutes > 720) {
            throw new FieldException("minutes", "المدة من ربع ساعة لـ 12 ساعة.");
        }
        Instant start = localStart.atZone(HospitalClock.ZONE).toInstant();
        Instant end = start.plus(Duration.ofMinutes(minutes));
        if (start.isBefore(now.minus(Duration.ofMinutes(10)))) {
            throw new FieldException("startsAt", "الميعاد ده فات.");
        }
        List<Surgery> clash = surgeries.findByHospitalIdAndRoomIdAndStatusInAndStartsAtLessThanAndEndsAtGreaterThan(h, room.getId(), HOLDS_TIME, end, start);
        if (!clash.isEmpty()) {
            Surgery x = clash.get(0);
            throw new ConflictException("ROOM_BUSY", room.getName() + " محجوزة من " + HM.format(x.getStartsAt()) + " لـ " + HM.format(x.getEndsAt())
                    + ". اختار وقت تاني أو غرفة تانية.");
        }
        if (!surgeries.findByHospitalIdAndAdmissionIdAndStatusInAndStartsAtLessThanAndEndsAtGreaterThan(h, admissionId, HOLDS_TIME, end, start).isEmpty()) {
            throw new ConflictException("PATIENT_BUSY", "المريض عنده عملية تانية في نفس الوقت.");
        }
        return surgeries.saveAndFlush(new Surgery(h, admissionId, procedureId, room.getId(), surgeon, anesthetist, start, end, surgeryConsent,
                anesthesiaConsent, by, requestKey));
    }

    @Transactional
    public SurgeryView consents(UUID id, boolean surgery, boolean anesthesia, String ip) {
        CurrentUser u = CurrentUser.require();
        Surgery s = require(id);
        s.setConsents(surgery, anesthesia);
        audit.record(u.hospitalId(), u.userId(), "SURGERY_CONSENTS", "surgery", id.toString(), ip);
        return views(List.of(s)).get(0);
    }

    @Transactional
    public SurgeryView start(UUID id, String ip) {
        CurrentUser u = CurrentUser.require();
        Surgery s = require(id);
        admissions.requireActive(s.getAdmissionId());
        rooms.lockByIdAndHospitalId(s.getRoomId(), u.hospitalId()).orElseThrow(NotFoundException::new);
        if (surgeries.existsByHospitalIdAndRoomIdAndStatus(u.hospitalId(), s.getRoomId(), SurgeryStatus.IN_PROGRESS)) {
            throw new ConflictException("ROOM_IN_USE", "فيه عملية تانية شغالة في الغرفة دي.");
        }
        s.start(Instant.now());
        audit.record(u.hospitalId(), u.userId(), "SURGERY_STARTED", "surgery", id.toString(), ip);
        return views(List.of(s)).get(0);
    }

    /** Finishing charges the procedure to the patient's account, once, at the price list in force. */
    @Transactional
    public SurgeryView finish(UUID id, String ip) {
        CurrentUser u = CurrentUser.require();
        Surgery s = require(id);
        s.finish(Instant.now());
        Admission a = admissions.require(s.getAdmissionId());
        Procedure p = procedures.findByIdAndHospitalId(s.getProcedureId(), u.hospitalId()).orElseThrow(NotFoundException::new);
        billing.chargeItem(a, ChargeKind.SURGERY, s.getId(), ItemType.SURGERY, p.getCode(), "عملية: " + p.getNameAr(), 1, u.userId());
        audit.record(u.hospitalId(), u.userId(), "SURGERY_FINISHED", "surgery", id.toString(), ip);
        return views(List.of(s)).get(0);
    }

    /** Postponing closes this booking with the reason; a new time, if given, is a new booking that must be free too. */
    @Transactional
    public SurgeryView postpone(UUID id, String reason, LocalDateTime newStart, String ip) {
        CurrentUser u = CurrentUser.require();
        Surgery s = require(id);
        Instant now = Instant.now();
        s.postpone(reason.strip(), u.userId(), now);
        surgeries.flush();
        if (newStart != null) {
            int minutes = (int) Duration.between(s.getStartsAt(), s.getEndsAt()).toMinutes();
            Surgery next = place(u.hospitalId(), s.getAdmissionId(), s.getProcedureId(), s.getRoomId(), s.getSurgeon(), s.getAnesthetist(), newStart,
                    minutes, s.isSurgeryConsent(), s.isAnesthesiaConsent(), u.userId(), null, now);
            s.rescheduledTo(next.getId());
        }
        audit.record(u.hospitalId(), u.userId(), "SURGERY_POSTPONED", "surgery", id.toString(), ip);
        return views(List.of(s)).get(0);
    }

    /** Signed by whoever saves it. A second save is a new version; earlier versions stay readable. */
    @Transactional
    public SurgeryDetail report(UUID id, ReportInput in, String ip) {
        CurrentUser u = CurrentUser.require();
        Surgery s = require(id);
        if (s.getStatus() != SurgeryStatus.IN_PROGRESS && s.getStatus() != SurgeryStatus.DONE) {
            throw new ConflictException("SURGERY_STATE", "التقرير بيتكتب بعد بداية العملية.");
        }
        int next = reports.findByHospitalIdAndSurgeryIdOrderByVersionNoDesc(u.hospitalId(), s.getId()).stream()
                .mapToInt(SurgeryReport::getVersionNo).max().orElse(0) + 1;
        reports.save(new SurgeryReport(u.hospitalId(), s.getId(), next, in.preDiagnosis().strip(), in.postDiagnosis().strip(), in.steps().strip(),
                Text.clean(in.complications()), u.userId()));
        audit.record(u.hospitalId(), u.userId(), "SURGERY_REPORT_SIGNED", "surgery", id.toString(), ip);
        reports.flush();
        return detail(id);
    }

    static Collection<SurgeryStatus> open() {
        return OPEN;
    }
}
