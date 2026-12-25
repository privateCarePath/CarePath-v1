package com.carepath.licence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.carepath.domain.PlatformAdminAuditAction;
import com.carepath.repository.DoctorLicenceRepository;
import com.carepath.repository.PlatformAdminAuditLogRepository;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.KeysetCursor;
import com.carepath.service.PlatformAdminAuditWriter;
import com.carepath.web.dto.DoctorReviewDetail;
import com.carepath.web.dto.DoctorReviewPage;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The operator's side of the licence check: who waits, one request, and the decisions on it. */
@Service
public class DoctorReviewService {

    private static final int PAGE = 50;
    private static final int SAME_NUMBER_SHOWN = 20;
    /** A login's latest requests; nobody sends more than a few. */
    private static final int HISTORY_REQUESTS = 50;
    /** Before every request when the oldest comes first, as {@link KeysetCursor#START} is when the newest does. */
    private static final KeysetCursor OLDEST = new KeysetCursor(Instant.EPOCH.atOffset(ZoneOffset.UTC), 0);

    private final DoctorLicenceRepository licences;
    private final PlatformAdminAuditLogRepository auditLog;
    private final PlatformAdminAuditWriter audit;

    public DoctorReviewService(DoctorLicenceRepository licences, PlatformAdminAuditLogRepository auditLog,
                               PlatformAdminAuditWriter audit) {
        this.licences = licences;
        this.auditLog = auditLog;
        this.audit = audit;
    }

    /**
     * The doctors whose latest request is in this state, while they work at a clinic that is pending or
     * verified (LIC-14). Who waits longest comes first; every other list starts with the newest.
     */
    @Transactional(readOnly = true)
    public DoctorReviewPage page(LicenceState state, String cursorToken) {
        KeysetCursor after = KeysetCursor.decode(cursorToken);
        List<LicenceRow> found;
        if (state == LicenceState.PENDING) {
            KeysetCursor from = after == null ? OLDEST : after;
            found = licences.findListedOldestFirst(state.name(), from.at(), from.id(), PAGE + 1);
        } else {
            KeysetCursor from = after == null ? KeysetCursor.START : after;
            found = licences.findListedNewestFirst(state.name(), from.at(), from.id(), PAGE + 1);
        }
        List<DoctorReviewPage.Item> shown = found.stream().limit(PAGE).map(DoctorReviewService::item).toList();
        String next = found.size() <= PAGE ? null
                : new KeysetCursor(shown.getLast().sentAt(), shown.getLast().id()).encode();
        return new DoctorReviewPage(shown, licences.countListed(LicenceState.PENDING.name()), next);
    }

    @Transactional(readOnly = true)
    public DoctorReviewDetail detail(long id) {
        DoctorLicence licence = licences.findById(id)
                .orElseThrow(() -> new DomainException(DomainError.LICENCE_NOT_FOUND));
        LicenceHolder holder = licences.findHolder(id);
        List<DoctorReviewDetail.SameNumber> same = licences.findSameNumber(id, SAME_NUMBER_SHOWN).stream()
                .map(row -> new DoctorReviewDetail.SameNumber(row.getId(), row.getFullName(), row.getClinicName(),
                        LicenceStatus.valueOf(row.getState())))
                .toList();
        return new DoctorReviewDetail(id, licence.getState(), holder.getFullName(), holder.getEmail(),
                holder.getSpecialty(),
                new DoctorReviewDetail.Clinic(holder.getClinicId(), holder.getClinicName(), holder.getClinicPhone(),
                        holder.getClinicStatus()),
                licence.getSyndicate(), licence.getNumber(), licence.getSubmittedAt(), licence.getDecidedAt(),
                licence.getReason(), same, history(licence.getAppUserId()));
    }

    /** What the login sent and what was decided on it, newest first. */
    private List<DoctorReviewDetail.HistoryEntry> history(long appUserId) {
        Map<Long, DoctorLicence> sent = licences.findRecent(appUserId, HISTORY_REQUESTS).stream()
                .collect(Collectors.toMap(DoctorLicence::getId, Function.identity()));
        List<DoctorReviewDetail.HistoryEntry> entries = new ArrayList<>();
        auditLog.findLicenceDecisions(sent.keySet()).forEach(decision -> {
            DoctorLicence on = sent.get(decision.getDoctorLicenceId());
            entries.add(new DoctorReviewDetail.HistoryEntry(decision.getAction(), decision.getCreatedAt(),
                    on.getSyndicate(), on.getNumber(), decision.getReason()));
        });
        sent.values().stream().sorted(Comparator.comparing(DoctorLicence::getId).reversed())
                .forEach(l -> entries.add(new DoctorReviewDetail.HistoryEntry("SENT", l.getSubmittedAt(),
                        l.getSyndicate(), l.getNumber(), null)));
        entries.sort(Comparator.comparing(DoctorReviewDetail.HistoryEntry::at).reversed());
        return entries;
    }

    /** Both checks are needed (LIC-10), and are recorded with the decision. */
    @Transactional
    public void verify(long id, Set<DoctorCheck> checks, long platformAdminId) {
        DoctorLicence licence = find(id);
        if (!checks.containsAll(Set.of(DoctorCheck.values()))) {
            throw new DomainException(DomainError.LICENCE_CHECKS_REQUIRED);
        }
        decide(licence, LicenceState.PENDING, LicenceState.VERIFIED, null, PlatformAdminAuditAction.DOCTOR_VERIFY,
                "checks:" + DoctorCheck.REGISTER + "," + DoctorCheck.CARD, platformAdminId);
    }

    @Transactional
    public void reject(long id, String reason, long platformAdminId) {
        decide(find(id), LicenceState.PENDING, LicenceState.REJECTED, reason, PlatformAdminAuditAction.DOCTOR_REJECT,
                reason, platformAdminId);
    }

    /** Works on the doctor's next request; the visits they recorded stay (LIC-12). */
    @Transactional
    public void withdraw(long id, String reason, long platformAdminId) {
        decide(find(id), LicenceState.VERIFIED, LicenceState.WITHDRAWN, reason,
                PlatformAdminAuditAction.DOCTOR_WITHDRAW, reason, platformAdminId);
    }

    private DoctorLicence find(long id) {
        return licences.findById(id).orElseThrow(() -> new DomainException(DomainError.LICENCE_NOT_FOUND));
    }

    /** Changes the request only while it is still in {@code from}: the doctor or another tab may be first (LIC-9). */
    private void decide(DoctorLicence licence, LicenceState from, LicenceState to, String reason,
                        PlatformAdminAuditAction action, String auditReason, long platformAdminId) {
        if (licences.decide(licence.getId(), from, to, reason, OffsetDateTime.now()) == 0) {
            throw new DomainException(DomainError.LICENCE_CHANGED);
        }
        audit.recordLicenceDecision(action, platformAdminId, licence.getClinicId(), licence.getId(), auditReason);
    }

    private static DoctorReviewPage.Item item(LicenceRow row) {
        return new DoctorReviewPage.Item(row.getId(), row.getFullName(), row.getClinicId(), row.getClinicName(),
                row.getSpecialty(), Syndicate.valueOf(row.getSyndicate()), row.getNumber(),
                row.getSentAt().atOffset(ZoneOffset.UTC));
    }
}
