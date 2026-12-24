package com.carepath.audit;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import com.carepath.patient.Patient;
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
 * The clinic administrator's view of one file's access log, newest first, paged
 * by an opaque keyset cursor. The file is named by its number: an administrator has no
 * patient search (SEC-R5). The default list has the lines the patient's own page has.
 * Reading the log is deliberately not itself logged (AUD-R11). {@code actor_staff_types} is rendered for display only.
 */
@Service
public class AccessLogReader {

    public static final int DEFAULT_SIZE = 25;
    public static final int MAX_SIZE = 100;

    /** A day is counted as the clinic counts it. */
    private static final ZoneId CAIRO = ZoneId.of("Africa/Cairo");

    private final PatientRepository patients;
    private final AccessLogRepository accessLog;

    public AccessLogReader(PatientRepository patients, AccessLogRepository accessLog) {
        this.patients = patients;
        this.accessLog = accessLog;
    }

    /** With {@code day}, that day and earlier; a cursor already says where to go on, so it wins. */
    @Transactional(readOnly = true)
    public AccessLogPage page(long fileNo, LocalDate day, boolean everything, String cursorToken, Integer size) {
        int pageSize = size == null ? DEFAULT_SIZE : size;
        if (pageSize < 1 || pageSize > MAX_SIZE) {
            throw new DomainException(DomainError.INVALID_PAGINATION);
        }
        KeysetCursor after = KeysetCursor.decode(cursorToken);
        if (after == null) {
            after = day == null ? KeysetCursor.START : endOf(day);
        }
        // Through the tenant repository: another clinic's file is the same 404 as none.
        Patient file = patients.findByFileNo(fileNo)
                .orElseThrow(() -> new DomainException(DomainError.PATIENT_NOT_FOUND));

        List<Object[]> rows = accessLog.page(boundFacility(), file.getId(), everything,
                PatientActivity.shownActions(), after.at(), after.id(), pageSize + 1);

        boolean more = rows.size() > pageSize;
        List<AccessLogEntry> items = new ArrayList<>(Math.min(rows.size(), pageSize));
        KeysetCursor last = null;
        for (int i = 0; i < Math.min(rows.size(), pageSize); i++) {
            Object[] row = rows.get(i);
            OffsetDateTime at = toOffsetDateTime(row[1]);
            items.add(new AccessLogEntry(at, (String) row[5], (String) row[2], (String) row[3], (String) row[4]));
            last = new KeysetCursor(at, ((Number) row[0]).longValue());
        }
        return new AccessLogPage(fileNo, mainFileNo(file), linkedFileNos(file), items,
                more && last != null ? last.encode() : null);
    }

    /** Before the first row of the next day. The day may be an hour short or long, when the clocks change. */
    private static KeysetCursor endOf(LocalDate day) {
        if (day.getYear() < 2000 || day.getYear() > 2999) {
            throw new DomainException(DomainError.INVALID_PAGINATION);
        }
        return new KeysetCursor(day.plusDays(1).atStartOfDay(CAIRO).toOffsetDateTime(), 0);
    }

    private Long mainFileNo(Patient file) {
        return file.getMainPatientId() == null ? null
                : patients.findById(file.getMainPatientId()).orElseThrow().getFileNo();
    }

    private List<Long> linkedFileNos(Patient file) {
        return patients.findByMainPatientIdOrderByFileNoAsc(file.getId()).stream().map(Patient::getFileNo).toList();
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
