package com.carepath.share;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.carepath.portal.PortalVisitService;
import com.carepath.repository.RecordShareRepository;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.web.dto.PortalRecordShareResponse;
import com.carepath.web.dto.PortalRecordShareResponse.Openings;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** "Who can see my record": what the patient agreed to, when it was opened, and Stop (SHR-9, SHR-11). */
@Service
public class PatientShareService {

    private static final int NEWEST_SHARES = 50;
    private static final int NEWEST_OPENINGS = 20;

    private final RecordShareRepository shares;
    private final PortalVisitService reads;
    private final TransactionTemplate transaction;

    public PatientShareService(RecordShareRepository shares, PortalVisitService reads,
                               PlatformTransactionManager transactionManager) {
        this.shares = shares;
        this.reads = reads;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setReadOnly(true);
    }

    /** It spends from the allowance of the other portal pages, before a transaction holds a connection. */
    @PreAuthorize("hasRole('PATIENT')")
    public List<PortalRecordShareResponse> list(long accountId) {
        reads.spendOneRead(accountId);
        return transaction.execute(tx -> mine(accountId));
    }

    /** The open ones first, and none from before the account's last setup. Also what the patient gets back when they agree. */
    List<PortalRecordShareResponse> mine(long accountId) {
        List<PatientShareRow> rows = shares.findMine(accountId, NEWEST_SHARES);
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Long> ids = rows.stream().map(PatientShareRow::getId).toList();
        Map<Long, List<SharedClinicRow>> clinics = shares.findClinics(accountId, ids).stream()
                .collect(Collectors.groupingBy(SharedClinicRow::getShareId));
        Map<Long, List<ShareOpeningRow>> openings = shares.findOpenings(accountId, ids, NEWEST_OPENINGS).stream()
                .collect(Collectors.groupingBy(ShareOpeningRow::getShareId));
        return rows.stream().map(row -> view(row, clinics.getOrDefault(row.getId(), List.of()),
                openings.getOrDefault(row.getId(), List.of()))).toList();
    }

    /** At once: the doctor's next request finds nothing. Never limited, and fine to press twice. */
    @PreAuthorize("hasRole('PATIENT')")
    @Transactional
    public void stop(long accountId, long shareId) {
        if (shares.stop(shareId, accountId) == 0 && !shares.isMine(shareId, accountId)) {
            throw new DomainException(DomainError.RECORD_SHARE_NOT_FOUND);
        }
    }

    private static PortalRecordShareResponse view(PatientShareRow row, List<SharedClinicRow> clinics,
                                                  List<ShareOpeningRow> openings) {
        ShareEnding ended = ending(row);
        return new PortalRecordShareResponse(row.getId(), row.getDoctorName(), row.getDoctorSpecialty(), row.getClinic(),
                clinics.stream().filter(clinic -> clinic.isLinked() || !row.isOpen()).map(SharedClinicRow::getName).toList(),
                utc(row.getAgreedAt()), utc(row.getExpiresAt()), row.isOpen(), ended, endedAt(row, ended),
                new Openings(openings.isEmpty() ? 0 : openings.getFirst().getTotal(),
                        openings.stream().map(opening -> utc(opening.getOpenedAt())).toList()));
    }

    private static ShareEnding ending(PatientShareRow row) {
        if (row.isOpen()) {
            return null;
        }
        if (row.getEndReason() != null) {
            return row.getEndReason();
        }
        return row.isExpired() ? ShareEnding.EXPIRED : ShareEnding.CLOSED;
    }

    private static OffsetDateTime endedAt(PatientShareRow row, ShareEnding ended) {
        return switch (ended) {
            case STOPPED, REPLACED -> utc(row.getEndedAt());
            case EXPIRED -> utc(row.getExpiresAt());
            case CLOSED -> null;
            case null -> null;
        };
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
