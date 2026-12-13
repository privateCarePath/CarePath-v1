package eg.wmsolutions.hospital.dev;

import eg.wmsolutions.hospital.adt.Admission;
import eg.wmsolutions.hospital.adt.AdmissionRepository;
import eg.wmsolutions.hospital.adt.PayerType;
import eg.wmsolutions.hospital.common.Counters;
import eg.wmsolutions.hospital.patients.Gender;
import eg.wmsolutions.hospital.patients.Patient;
import eg.wmsolutions.hospital.patients.PatientRepository;
import eg.wmsolutions.hospital.adt.Bed;
import eg.wmsolutions.hospital.adt.BedRepository;
import eg.wmsolutions.hospital.adt.BedStatus;
import eg.wmsolutions.hospital.adt.Ward;
import eg.wmsolutions.hospital.adt.WardRepository;
import eg.wmsolutions.hospital.identity.AppUser;
import eg.wmsolutions.hospital.identity.AppUserRepository;
import eg.wmsolutions.hospital.identity.Department;
import eg.wmsolutions.hospital.identity.HospitalService;
import java.util.EnumSet;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Local development only: a demo hospital, one user per department, two wards. Never active in prod. */
@Component
@Profile("dev")
public class DevDataSeeder implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(DevDataSeeder.class);
    static final String DEV_PASSWORD = "Dev-Only-123";

    private final HospitalService hospitals;
    private final AppUserRepository users;
    private final WardRepository wards;
    private final BedRepository beds;
    private final PasswordEncoder encoder;
    private final PatientRepository patients;
    private final AdmissionRepository admissions;
    private final Counters counters;

    public DevDataSeeder(HospitalService hospitals, AppUserRepository users, WardRepository wards, BedRepository beds, PasswordEncoder encoder,
                         PatientRepository patients, AdmissionRepository admissions, Counters counters) {
        this.hospitals = hospitals;
        this.users = users;
        this.wards = wards;
        this.beds = beds;
        this.encoder = encoder;
        this.patients = patients;
        this.admissions = admissions;
        this.counters = counters;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (users.existsByUsername("admin")) {
            return;
        }
        UUID h = hospitals.create("مستشفى تجريبي").getId();
        UUID receptionId = null;
        for (Department d : Department.values()) {
            AppUser u = new AppUser(h, d.name().toLowerCase(), "مستخدم " + d.name().toLowerCase(), EnumSet.of(d));
            u.setPasswordHash(encoder.encode(DEV_PASSWORD));
            users.save(u);
            if (d == Department.RECEPTION) {
                receptionId = u.getId();
            }
        }
        AppUser multi = new AppUser(h, "reception.nurse", "موظف استقبال وتمريض", EnumSet.of(Department.RECEPTION, Department.NURSE));
        multi.setPasswordHash(encoder.encode(DEV_PASSWORD));
        users.save(multi);
        Ward surgery = wards.save(new Ward(h, "جراحة", "الدور الثاني"));
        Ward medicine = wards.save(new Ward(h, "باطنة", "الدور الثالث"));
        // OCCUPIED beds get a real patient and admission, so the board, transfers and the rules all hold.
        String[] statuses = {"OCCUPIED", "OCCUPIED", "FREE", "CLEANING", "OCCUPIED", "RESERVED", "FREE", "FREE"};
        String[] names = {"إبراهيم حسن", "سعاد محمود", "كريم عبد الله", "هدى سمير", "ماجد فتحي", "نجلاء رضا"};
        int next = 0;
        for (int i = 0; i < 8; i++) {
            Bed s1 = beds.save(new Bed(h, surgery.getId(), String.valueOf(201 + i), i % 2 == 0 ? "FIRST" : "SECOND", BedStatus.valueOf(statuses[i])));
            Bed s2 = beds.save(new Bed(h, medicine.getId(), String.valueOf(301 + i), "FIRST", BedStatus.valueOf(statuses[(i + 3) % 8])));
            for (Bed bed : new Bed[] {s1, s2}) {
                if (bed.getStatus() == BedStatus.OCCUPIED && next < names.length) {
                    Patient p = patients.save(new Patient(h, String.valueOf(counters.next(h, "MRN")), names[next],
                            null, null, next % 2 == 0 ? Gender.MALE : Gender.FEMALE, null, receptionId));
                    admissions.save(new Admission(h, "A-DEV-" + counters.next(h, "ADMISSION"), p.getId(), bed.getId(), "د. سامي",
                            "بيانات تجريبية", PayerType.CASH, null, receptionId, null, null));
                    next++;
                } else if (bed.getStatus() == BedStatus.OCCUPIED) {
                    bed.setStatus(BedStatus.FREE);
                }
            }
        }
        log.info("Dev data ready: users admin, reception, doctor, nurse, finance, pharmacy, lab, outpatient, reception.nurse (password {})", DEV_PASSWORD);
    }
}
