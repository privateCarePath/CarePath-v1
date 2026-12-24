package com.carepath.portal;

import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;

import com.carepath.audit.AuditAction;
import com.carepath.audit.PatientActivity;
import com.carepath.domain.StaffType;
import com.carepath.repository.PortalAccessLogRepository;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.KeysetCursor;
import com.carepath.web.dto.PortalAccessEntry;
import com.carepath.web.dto.PortalAccessLogPage;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * The patient reads when clinic staff opened or changed their record. Reading it writes no row (PAL-9).
 * It spends from the same allowance as the visits, before a database connection is taken.
 */
@Service
public class PortalAccessLogService {

    static final int DEFAULT_SIZE = 25;
    static final int MAX_SIZE = 100;

    private final PortalAccessLogRepository accessLog;
    private final PortalVisitService reads;
    private final PortalCursorCipher cursors;

    public PortalAccessLogService(PortalAccessLogRepository accessLog, PortalVisitService reads,
                                  PortalCursorCipher cursors) {
        this.accessLog = accessLog;
        this.reads = reads;
        this.cursors = cursors;
    }

    @PreAuthorize("hasRole('PATIENT')")
    public PortalAccessLogPage page(long accountId, String cursorToken, Integer size) {
        int pageSize = size == null ? DEFAULT_SIZE : size;
        if (pageSize < 1 || pageSize > MAX_SIZE) {
            throw new DomainException(DomainError.INVALID_PAGINATION);
        }
        KeysetCursor given = cursors.open(cursorToken, accountId);
        KeysetCursor after = given == null ? KeysetCursor.START : given;
        reads.spendOneRead(accountId);

        List<PortalAccessRow> found = accessLog.findPage(accountId, PatientActivity.shownActions(), after.at(),
                after.id(), pageSize + 1);
        if (found.size() <= pageSize) {
            return new PortalAccessLogPage(entries(found), null);
        }
        List<PortalAccessRow> shown = found.subList(0, pageSize);
        PortalAccessRow last = shown.getLast();
        KeysetCursor next = new KeysetCursor(last.getAt().atOffset(ZoneOffset.UTC), last.getId());
        return new PortalAccessLogPage(entries(shown), cursors.seal(next, accountId));
    }

    private static List<PortalAccessEntry> entries(List<PortalAccessRow> rows) {
        return rows.stream()
                .map(row -> new PortalAccessEntry(row.getAt().atOffset(ZoneOffset.UTC), row.getClinic(),
                        roles(row.getStaffTypes()),
                        PatientActivity.of(AuditAction.valueOf(row.getAction())).orElseThrow()))
                .toList();
    }

    /** The recorded jobs, without any that staff can no longer have. */
    private static List<StaffType> roles(String recorded) {
        if (recorded == null) {
            return List.of();
        }
        List<String> names = Arrays.asList(recorded.split(","));
        return Arrays.stream(StaffType.values()).filter(type -> names.contains(type.name())).toList();
    }
}
