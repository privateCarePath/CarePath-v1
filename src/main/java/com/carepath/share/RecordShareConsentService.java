package com.carepath.share;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.carepath.config.RateLimitConfig;
import com.carepath.repository.PatientAccountRepository;
import com.carepath.repository.RecordShareRepository;
import com.carepath.repository.RecordShareRequestRepository;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.CarePathSecurityProperties.RateLimit.Bucket;
import com.carepath.security.PatientPrincipal;
import com.carepath.security.RateLimiter;
import com.carepath.security.RedisRateLimiter.FailMode;
import com.carepath.security.Tokens;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.web.dto.AgreeRecordShareRequest;
import com.carepath.web.dto.PortalRecordShareResponse;
import com.carepath.web.dto.RecordShareOfferResponse;
import com.carepath.web.dto.RecordShareOfferResponse.Consent;
import com.carepath.web.dto.RecordShareOfferResponse.OfferedClinic;
import com.carepath.web.dto.RecordShareOfferResponse.SharedNow;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The patient's answer to a doctor's code (SHR-2 to SHR-5). A code that doesn't work for this account gets one answer,
 * whatever the reason, and stays usable for the patient it was made for.
 *
 * <p>An answer takes the account's lock before the request's row, so a new password, a clinic removing its link and a
 * second press each come either before it, and are seen, or after it.
 */
@Service
public class RecordShareConsentService {

    private final RecordShareRequestRepository requests;
    private final RecordShareRepository shares;
    private final PatientAccountRepository accounts;
    private final PatientShareService mine;
    private final RecordSharing sharing;
    private final RateLimiter limiter;
    private final TransactionTemplate transaction;

    public RecordShareConsentService(RecordShareRequestRepository requests, RecordShareRepository shares,
                                     PatientAccountRepository accounts, PatientShareService mine, RecordSharing sharing,
                                     RateLimitConfig rateLimits, CarePathSecurityProperties properties,
                                     PlatformTransactionManager transactionManager) {
        this.requests = requests;
        this.shares = shares;
        this.accounts = accounts;
        this.mine = mine;
        this.sharing = sharing;
        Bucket bucket = properties.getRateLimit().getRecordShareAnswerAccount();
        this.limiter = rateLimits.limiter("record-share-answer-account", bucket.getCapacity(), bucket.getWindow(),
                FailMode.CLOSED);
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** Who asks, for which clinics, and the text. It changes nothing, so it can be opened again. */
    @PreAuthorize("hasRole('PATIENT')")
    public RecordShareOfferResponse open(PatientPrincipal patient, String token, ShareLanguage language) {
        spendOne(patient);
        return transaction.execute(tx -> {
            Answered code = usable(patient, token);
            OffsetDateTime until = utc(code.request().shareUntil());
            return new RecordShareOfferResponse(code.offer().getDoctorName(), code.offer().getDoctorSpecialty(),
                    code.offer().getClinic(), offered(patient, code.request()),
                    new Consent(ConsentText.VERSION, language, ConsentText.text(language, code.offer().getDoctorName(),
                            code.offer().getClinic(), until)),
                    until, utc(code.request().getExpiresAt()), sharedNow(patient, code.request()), sharing.isTrial() ? true : null);
        });
    }

    /** Exactly the clinics that were ticked. It ends the older share with the same doctor, if any. */
    @PreAuthorize("hasRole('PATIENT')")
    public PortalRecordShareResponse agree(PatientPrincipal patient, AgreeRecordShareRequest answer) {
        spendOne(patient);
        return transaction.execute(tx -> {
            accounts.lock(patient.patientAccountId());
            RecordShareRequest request = usable(patient, answer.token()).request();
            Set<Long> chosen = new LinkedHashSet<>(answer.clinicIds());
            Set<Long> offered = offered(patient, request).stream().map(OfferedClinic::id).collect(Collectors.toSet());
            if (!offered.containsAll(chosen)) {
                throw new DomainException(DomainError.RECORD_SHARE_CLINICS_CHANGED);
            }
            if (!ConsentText.VERSION.equals(answer.consentVersion())) {
                throw new DomainException(DomainError.RECORD_SHARE_TEXT_CHANGED);
            }
            shares.replaceOpen(request.getAppUserId(), request.getPatientId());
            RecordShare share = shares.saveAndFlush(RecordShare.agreedTo(request, patient.patientAccountId(),
                    patient.credentialVersion(), answer.language()));
            shares.addClinics(share.getId(), patient.patientAccountId(), chosen);
            request.use(OffsetDateTime.now());
            return mine.mine(patient.patientAccountId()).stream().filter(row -> row.id() == share.getId()).findFirst()
                    .orElseThrow(() -> new IllegalStateException("A share that was just agreed to isn't in the list"));
        });
    }

    /** "No". The doctor isn't told: their screen goes on waiting until the code's time is over. */
    @PreAuthorize("hasRole('PATIENT')")
    public void refuse(PatientPrincipal patient, String token) {
        spendOne(patient);
        transaction.executeWithoutResult(tx -> {
            accounts.lock(patient.patientAccountId());
            usable(patient, token).request().refuse(OffsetDateTime.now());
        });
    }

    private record Answered(RecordShareRequest request, ShareOfferRow offer) {
    }

    /** The code's row, taken, and who asks with it; or the one refusal. The row is taken before it is judged. */
    private Answered usable(PatientPrincipal patient, String token) {
        String hash = Tokens.sha256Hex(token);
        return requests.findByTokenHash(hash)
                .flatMap(request -> requests.findOffer(hash, patient.patientAccountId(), patient.credentialVersion())
                        .map(offer -> new Answered(request, offer)))
                .orElseThrow(() -> new DomainException(DomainError.RECORD_SHARE_REQUEST_INVALID));
    }

    private List<OfferedClinic> offered(PatientPrincipal patient, RecordShareRequest request) {
        return shares.findOffered(patient.patientAccountId(), request.getFacilityId()).stream()
                .map(row -> new OfferedClinic(row.getId(), row.getName())).toList();
    }

    /** Only ever the patient's own shares, so the doctor's side learns nothing from it. */
    private SharedNow sharedNow(PatientPrincipal patient, RecordShareRequest request) {
        List<SharedNowRow> rows = shares.findSharedNow(patient.patientAccountId(), request.getAppUserId(),
                request.getPatientId());
        return rows.isEmpty() ? null : new SharedNow(rows.stream().map(SharedNowRow::getClinic).toList(),
                rows.getFirst().getExpiresAt().atOffset(ZoneOffset.UTC));
    }

    private void spendOne(PatientPrincipal patient) {
        if (!limiter.tryConsume("account:" + patient.patientAccountId())) {
            throw new DomainException(DomainError.RATE_LIMITED);
        }
    }

    private static OffsetDateTime utc(OffsetDateTime time) {
        return time.withOffsetSameInstant(ZoneOffset.UTC);
    }
}
