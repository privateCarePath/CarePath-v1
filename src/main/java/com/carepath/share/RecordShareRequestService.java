package com.carepath.share;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import com.carepath.config.AppProperties;
import com.carepath.config.RateLimitConfig;
import com.carepath.domain.StaffType;
import com.carepath.licence.DoctorGate;
import com.carepath.patient.Patient;
import com.carepath.repository.PatientRepository;
import com.carepath.repository.RecordShareRequestRepository;
import com.carepath.repository.SharedRecordRepository;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.CarePathSecurityProperties.RateLimit.Bucket;
import com.carepath.security.RateLimiter;
import com.carepath.security.RedisRateLimiter.FailMode;
import com.carepath.security.Tokens;
import com.carepath.service.CurrentStaff;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.StaffGrants;
import com.carepath.web.dto.RecordShareRequestResponse;
import com.carepath.web.dto.RecordShareStateResponse;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The doctor's side before there is a share: a code for the patient's phone, and whether to keep waiting (SHR-1 to
 * SHR-4). Nothing here depends on whether the patient has an account, so nothing here can tell the doctor.
 */
@Service
public class RecordShareRequestService {

    private final PatientRepository patients;
    private final RecordShareRequestRepository requests;
    private final SharedRecordRepository shared;
    private final StaffGrants grants;
    private final DoctorGate gate;
    private final AppProperties app;
    private final RecordSharing sharing;
    private final RateLimiter limiter;
    private final TransactionTemplate transaction;

    public RecordShareRequestService(PatientRepository patients, RecordShareRequestRepository requests,
                                     SharedRecordRepository shared, StaffGrants grants, DoctorGate gate,
                                     AppProperties app, RecordSharing sharing, RateLimitConfig rateLimits,
                                     CarePathSecurityProperties properties,
                                     PlatformTransactionManager transactionManager) {
        this.patients = patients;
        this.requests = requests;
        this.shared = shared;
        this.grants = grants;
        this.gate = gate;
        this.app = app;
        this.sharing = sharing;
        Bucket bucket = properties.getRateLimit().getRecordShareRequestUser();
        // Closed: the limit is what keeps a doctor from asking for one patient after another.
        this.limiter = rateLimits.limiter("record-share-request-user", bucket.getCapacity(), bucket.getWindow(),
                FailMode.CLOSED);
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** A code for this patient's phone. It ends the one this doctor asked for before. */
    @PreAuthorize("hasRole('DOCTOR')")
    public RecordShareRequestResponse ask(long patientId) {
        if (!limiter.tryConsume("user:" + CurrentStaff.caller().userId())) {
            throw new DomainException(DomainError.RATE_LIMITED);
        }
        return transaction.execute(tx -> create(patientId));
    }

    private RecordShareRequestResponse create(long patientId) {
        Patient file = requirePatient(patientId);
        if (file.getMainPatientId() != null) {
            throw new DomainException(DomainError.PATIENT_FILE_LINKED);
        }
        if (!"NATIONAL_ID".equals(file.getIdentifierType())) {
            throw new DomainException(DomainError.PORTAL_NEEDS_NATIONAL_ID);
        }
        long doctorId = CurrentStaff.caller().userId();
        long roleId = grants.active(StaffType.DOCTOR)
                .orElseThrow(() -> new DomainException(DomainError.DOCTOR_GRANT_REQUIRED));
        long licenceId = gate.verifiedLicence(doctorId);

        requests.lockDoctor(doctorId);
        OffsetDateTime now = OffsetDateTime.now();
        requests.replaceOpen(doctorId, patientId, now);
        String token = Tokens.newOpaqueToken();
        RecordShareRequest request = requests.save(new RecordShareRequest(CurrentStaff.clinicId(), patientId, doctorId,
                roleId, licenceId, CurrentStaff.caller().credentialVersion(), Tokens.sha256Hex(token), now));
        return new RecordShareRequestResponse(app.oneTimeLink("/portal/share", token), request.getExpiresAt());
    }

    /** What the screen may know while the QR is on it. It returns nothing medical, so it isn't logged. */
    @PreAuthorize("hasRole('DOCTOR')")
    @Transactional(readOnly = true)
    public RecordShareStateResponse state(long patientId) {
        requirePatient(patientId);
        long doctorId = CurrentStaff.caller().userId();
        // The code first: a yes that comes between the two reads then shows as the new share. The other way round the
        // screen would hear that the code is over and that nothing was opened.
        Optional<Instant> waiting = requests.findWaitingUntil(doctorId, patientId);
        Optional<Instant> open = shared.findOpenUntil(patientId, CurrentStaff.clinicId(), doctorId);
        if (open.isPresent()) {
            return state(RecordShareState.OPEN, open.get(), waiting.isPresent());
        }
        return waiting.map(until -> state(RecordShareState.WAITING, until, false))
                .orElseGet(() -> state(RecordShareState.NONE, null, false));
    }

    private RecordShareStateResponse state(RecordShareState state, Instant until, boolean newCodeWaiting) {
        return new RecordShareStateResponse(state, until == null ? null : until.atOffset(ZoneOffset.UTC),
                newCodeWaiting ? true : null, sharing.isTrial() ? true : null);
    }

    /** 404 for another clinic's patient: the tenant filter hides the row. */
    private Patient requirePatient(long patientId) {
        CurrentStaff.clinicId();
        return patients.findById(patientId).orElseThrow(() -> new DomainException(DomainError.PATIENT_NOT_FOUND));
    }
}
