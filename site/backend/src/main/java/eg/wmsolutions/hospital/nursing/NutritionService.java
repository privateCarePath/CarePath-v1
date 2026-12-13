package eg.wmsolutions.hospital.nursing;

import eg.wmsolutions.hospital.adt.Admission;
import eg.wmsolutions.hospital.adt.AdmissionService;
import eg.wmsolutions.hospital.audit.AuditService;
import eg.wmsolutions.hospital.common.ConflictException;
import eg.wmsolutions.hospital.common.HospitalClock;
import eg.wmsolutions.hospital.common.Text;
import eg.wmsolutions.hospital.identity.UserDirectory;
import eg.wmsolutions.hospital.security.CurrentUser;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Diet orders per patient and the ward's meal sheet for the kitchen and nurses. */
@Service
public class NutritionService {
    public record DietView(String id, DietType dietType, String note, String orderedBy, Instant orderedAt) {
    }

    public record MealView(MealStatus status, String note, String recordedBy, Instant recordedAt) {
    }

    public record PatientMeals(String admissionId, String patientName, String patientMrn, String bedCode, DietView diet,
                               Map<Meal, MealView> meals) {
    }

    public record WardMeals(LocalDate date, List<PatientMeals> patients) {
    }

    private final AdmissionService admissions;
    private final DietOrderRepository diets;
    private final MealRecordRepository meals;
    private final UserDirectory userDirectory;
    private final AuditService audit;

    public NutritionService(AdmissionService admissions, DietOrderRepository diets, MealRecordRepository meals, UserDirectory userDirectory,
                            AuditService audit) {
        this.admissions = admissions;
        this.diets = diets;
        this.meals = meals;
        this.userDirectory = userDirectory;
        this.audit = audit;
    }

    @Transactional
    public DietView orderDiet(UUID admissionId, DietType type, String note, String ip) {
        CurrentUser u = CurrentUser.require();
        Admission a = admissions.requireActive(admissionId);
        DietOrder d = diets.save(new DietOrder(u.hospitalId(), a.getId(), type, Text.clean(note), u.userId()));
        audit.record(u.hospitalId(), u.userId(), "DIET_ORDERED", "admission", admissionId.toString(), ip);
        return new DietView(d.getId().toString(), d.getDietType(), d.getNote(), userDirectory.names(List.of(u.userId())).get(u.userId()),
                d.getOrderedAt());
    }

    @Transactional(readOnly = true)
    public List<DietView> dietHistory(UUID admissionId) {
        UUID h = CurrentUser.require().hospitalId();
        admissions.require(admissionId);
        List<DietOrder> list = diets.findByHospitalIdAndAdmissionIdOrderByOrderedAtDesc(h, admissionId);
        Map<UUID, String> names = userDirectory.names(list.stream().map(DietOrder::getOrderedBy).collect(Collectors.toSet()));
        return list.stream().map(d -> new DietView(d.getId().toString(), d.getDietType(), d.getNote(), names.get(d.getOrderedBy()),
                d.getOrderedAt())).toList();
    }

    /** A patient without a diet order gets REGULAR. An NPO (صايم) patient is not served. */
    @Transactional
    public MealView recordMeal(UUID admissionId, LocalDate date, Meal meal, MealStatus status, String note, String ip) {
        CurrentUser u = CurrentUser.require();
        Admission a = admissions.requireActive(admissionId);
        LocalDate today = LocalDate.now(HospitalClock.ZONE);
        if (date.isAfter(today) || date.isBefore(today.minusDays(1))) {
            throw new ConflictException("MEAL_DATE", "تسجيل الوجبات للنهارده أو امبارح بس.");
        }
        DietType current = diets.findByHospitalIdAndAdmissionIdOrderByOrderedAtDesc(u.hospitalId(), a.getId()).stream()
                .findFirst().map(DietOrder::getDietType).orElse(DietType.REGULAR);
        if (current == DietType.NPO) {
            throw new ConflictException("PATIENT_NPO", "المريض صايم (NPO) بأمر الطبيب. مينفعش ياخد وجبة.");
        }
        if (meals.existsByHospitalIdAndAdmissionIdAndMealDateAndMeal(u.hospitalId(), a.getId(), date, meal)) {
            throw new ConflictException("MEAL_RECORDED", "الوجبة دي اتسجلت قبل كده.");
        }
        MealRecord m = meals.save(new MealRecord(u.hospitalId(), a.getId(), date, meal, status, current, Text.clean(note), u.userId()));
        audit.record(u.hospitalId(), u.userId(), "MEAL_" + status, "admission", admissionId.toString(), ip);
        return new MealView(m.getStatus(), m.getNote(), userDirectory.names(List.of(u.userId())).get(u.userId()), m.getRecordedAt());
    }

    @Transactional(readOnly = true)
    public WardMeals forWard(UUID wardId, LocalDate date) {
        UUID h = CurrentUser.require().hospitalId();
        LocalDate d = date == null ? LocalDate.now(HospitalClock.ZONE) : date;
        List<AdmissionService.AdmissionView> patients = admissions.activeInWard(wardId);
        List<UUID> ids = patients.stream().map(a -> UUID.fromString(a.id())).toList();
        Map<UUID, DietOrder> current = diets.findByHospitalIdAndAdmissionIdInOrderByOrderedAtDesc(h, ids).stream()
                .collect(Collectors.toMap(DietOrder::getAdmissionId, x -> x, (first, older) -> first));
        List<MealRecord> records = meals.findByHospitalIdAndAdmissionIdInAndMealDate(h, ids, d);
        Map<UUID, String> names = userDirectory.names(Stream.concat(current.values().stream().map(DietOrder::getOrderedBy),
                records.stream().map(MealRecord::getRecordedBy)).collect(Collectors.toSet()));
        Map<UUID, List<MealRecord>> byAdmission = records.stream().collect(Collectors.groupingBy(MealRecord::getAdmissionId));
        List<PatientMeals> out = patients.stream().map(a -> {
            UUID id = UUID.fromString(a.id());
            DietOrder o = current.get(id);
            Map<Meal, MealView> m = new EnumMap<>(Meal.class);
            for (MealRecord r : byAdmission.getOrDefault(id, List.of())) {
                m.put(r.getMeal(), new MealView(r.getStatus(), r.getNote(), names.get(r.getRecordedBy()), r.getRecordedAt()));
            }
            return new PatientMeals(a.id(), a.patient() == null ? null : a.patient().fullName(), a.patient() == null ? null : a.patient().mrn(),
                    a.bed() == null ? null : a.bed().code(),
                    o == null ? null : new DietView(o.getId().toString(), o.getDietType(), o.getNote(), names.get(o.getOrderedBy()), o.getOrderedAt()),
                    m);
        }).sorted(java.util.Comparator.comparing(PatientMeals::bedCode, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                .toList();
        return new WardMeals(d, out);
    }
}
