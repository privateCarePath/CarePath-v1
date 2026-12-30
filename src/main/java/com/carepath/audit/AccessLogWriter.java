package com.carepath.audit;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.carepath.domain.AccessLog;
import com.carepath.repository.AccessLogRepository;
import com.carepath.security.AuthenticatedUser;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one writer of {@code access_log} rows.
 *
 * <h2>The caller's transaction</h2>
 * Unlike the legacy writer (its own {@code REQUIRES_NEW} transaction), every row
 * here is written in the audited action's transaction ({@link Propagation#MANDATORY}):
 * an action that rolls back leaves no row claiming it happened, and an action whose
 * row cannot be written does not happen. The audited methods are therefore
 * transactional and never read-only.
 *
 * <h2>Who and whom</h2>
 * The actor is the signed-in staff principal: its clinic becomes {@code facility_id},
 * its user {@code user_id}, its grants {@code actor_staff_types} (display-only, never
 * an authorization input). {@code staff_role_id} stays null: a principal holds one
 * staff_role row per grant, and no single one of them performed the action. The
 * person behind each patient is read from the patient row at the actor's clinic; a
 * patient that is not there fails the action rather than log a cross-clinic read.
 *
 * <p>A patient reading their own files in the portal belongs to no clinic, so each row
 * takes its clinic from the file and names the portal account instead of a user.
 */
@Component
public class AccessLogWriter {

    private final AccessLogRepository accessLogs;

    public AccessLogWriter(AccessLogRepository accessLogs) {
        this.accessLogs = accessLogs;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordStaffAccess(AuditAction action, Collection<Long> patientIds) {
        AuthenticatedUser actor = currentStaff();
        Set<Long> distinct = new LinkedHashSet<>(patientIds);
        if (distinct.isEmpty()) {
            return;
        }
        // Not toMap, which refuses a null: a file without an ID names no person.
        Map<Long, Long> personByPatient = new HashMap<>();
        for (Object[] row : accessLogs.personIdsOfPatients(actor.facilityId(), distinct)) {
            personByPatient.put(((Number) row[0]).longValue(), row[1] == null ? null : ((Number) row[1]).longValue());
        }
        String actorStaffTypes = actor.staffTypes().stream().map(Enum::name).sorted().collect(Collectors.joining(","));
        for (Long patientId : distinct) {
            if (!personByPatient.containsKey(patientId)) {
                throw new IllegalStateException("An audited patient is not registered at the actor's clinic");
            }
            accessLogs.save(AccessLog.staffAccess(actor.facilityId(), actor.userId(), actorStaffTypes,
                    patientId, personByPatient.get(patientId), action));
        }
    }

    /**
     * As {@link #recordStaffAccess}, but only for the patients without such a row by the caller since then: a page
     * that reads its list again and again shows them once. A read that has something to write waits for the
     * caller's other reads and then looks again, so two at the same moment write it once.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordStaffAccessOnceSince(OffsetDateTime since, AuditAction action, Collection<Long> patientIds) {
        if (patientIds.isEmpty()) {
            return;
        }
        AuthenticatedUser actor = currentStaff();
        Set<Long> unwritten = unwritten(actor, since, action, patientIds);
        if (!unwritten.isEmpty()) {
            accessLogs.lockReader(actor.userId());
            recordStaffAccess(action, unwritten(actor, since, action, unwritten));
        }
    }

    private Set<Long> unwritten(AuthenticatedUser actor, OffsetDateTime since, AuditAction action, Collection<Long> patientIds) {
        Set<Long> unwritten = new LinkedHashSet<>(patientIds);
        accessLogs.patientsLoggedSince(actor.facilityId(), actor.userId(), action.name(), patientIds, since)
                .forEach(unwritten::remove);
        return unwritten;
    }

    /** One row per file the patient read. The caller has already scoped the files to the account. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordPatientAccess(AuditAction action, long patientAccountId, Collection<ClinicFile> files) {
        for (ClinicFile file : new LinkedHashSet<>(files)) {
            accessLogs.save(AccessLog.patientAccess(file.facilityId(), patientAccountId, file.patientId(),
                    file.personId(), action));
        }
    }

    private static AuthenticatedUser currentStaff() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return user;
        }
        // Every audited action runs behind staff authentication; reaching here means the
        // security context was lost, which must not be recorded as an anonymous access.
        throw new IllegalStateException("No authenticated staff member is bound to the current request");
    }
}
