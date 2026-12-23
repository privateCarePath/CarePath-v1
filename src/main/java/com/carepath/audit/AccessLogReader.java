package com.carepath.audit;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import com.carepath.repository.AccessLogRepository;
import com.carepath.repository.PatientRepository;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.KeysetCursor;
import com.carepath.tenant.TenantContext;
import com.carepath.tenant.TenantIsolationException;
import com.carepath.web.dto.AccessLogEntry;
import com.carepath.web.dto.AccessLogPage;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The clinic administrator's view of one patient's access log, newest first, paged
 * by an opaque keyset cursor. Reading the log is deliberately not itself logged
 * (AUD-R11). {@code actor_staff_types} is rendered for display only.
 */
@Service
public class AccessLogReader {

    public static final int DEFAULT_SIZE = 25;
    public static final int MAX_SIZE = 100;

    private final PatientRepository patients;
    private final AccessLogRepository accessLog;

    public AccessLogReader(PatientRepository patients, AccessLogRepository accessLog) {
        this.patients = patients;
        this.accessLog = accessLog;
    }

    @Transactional(readOnly = true)
    public AccessLogPage page(long patientId, String cursorToken, Integer size) {
        int pageSize = size == null ? DEFAULT_SIZE : size;
        if (pageSize < 1 || pageSize > MAX_SIZE) {
            throw new DomainException(DomainError.INVALID_PAGINATION);
        }
        KeysetCursor after = KeysetCursor.decode(cursorToken);
        // Through the tenant repository: another clinic's patient is the same 404 as none.
        patients.findById(patientId).orElseThrow(() -> new DomainException(DomainError.PATIENT_NOT_FOUND));
        long facilityId = boundFacility();

        List<Object[]> rows = after == null
                ? accessLog.firstPage(facilityId, patientId, pageSize + 1)
                : accessLog.pageAfter(facilityId, patientId, after.at(), after.id(), pageSize + 1);

        boolean more = rows.size() > pageSize;
        List<AccessLogEntry> items = new ArrayList<>(Math.min(rows.size(), pageSize));
        KeysetCursor last = null;
        for (int i = 0; i < Math.min(rows.size(), pageSize); i++) {
            Object[] row = rows.get(i);
            OffsetDateTime at = toOffsetDateTime(row[1]);
            items.add(new AccessLogEntry(at, (String) row[5], (String) row[2], (String) row[3], (String) row[4]));
            last = new KeysetCursor(at, ((Number) row[0]).longValue());
        }
        return new AccessLogPage(items, more && last != null ? last.encode() : null);
    }

    private static OffsetDateTime toOffsetDateTime(Object value) {
        if (value instanceof OffsetDateTime odt) {
            return odt.withOffsetSameInstant(ZoneOffset.UTC);
        }
        if (value instanceof Instant instant) {
            return instant.atOffset(ZoneOffset.UTC);
        }
        if (value instanceof Timestamp timestamp) {
            return timestamp.toInstant().atOffset(ZoneOffset.UTC);
        }
        throw new IllegalStateException("Unexpected timestamp type " + value.getClass().getName());
    }

    private static long boundFacility() {
        Long facilityId = TenantContext.get();
        if (facilityId == null) {
            throw new TenantIsolationException("No clinic is bound for an access-log read");
        }
        return facilityId;
    }
}
