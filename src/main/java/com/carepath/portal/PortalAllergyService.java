package com.carepath.portal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

import com.carepath.allergy.AllergyEnding;
import com.carepath.allergy.AllergyPicture;
import com.carepath.audit.AccessLogWriter;
import com.carepath.audit.AuditAction;
import com.carepath.repository.PatientAccountLinkRepository;
import com.carepath.repository.PortalAllergyRepository;
import com.carepath.web.dto.PortalAllergiesResponse;
import com.carepath.web.dto.PortalAllergiesResponse.Line;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The patient's own allergies, one answer per linked clinic (ALG-12). Scope, log and allowance are those of
 * {@link PortalVisitService}, and what a clinic's lines say is worked out where the staff pages' is.
 */
@Service
public class PortalAllergyService {

    /** How a line ended doesn't reach the portal, only that it did. */
    private static final AllergyPicture.Shape<PortalAllergyRow> SHAPE = new AllergyPicture.Shape<>(
            PortalAllergyRow::getId, PortalAllergyRow::getKind, row -> row.isEnded() ? AllergyEnding.REMOVED : null);

    private final PortalAllergyRepository allergies;
    private final PatientAccountLinkRepository links;
    private final PortalVisitService reads;
    private final AccessLogWriter accessLog;
    private final TransactionTemplate snapshot;

    public PortalAllergyService(PortalAllergyRepository allergies, PatientAccountLinkRepository links,
                                PortalVisitService reads, AccessLogWriter accessLog,
                                PlatformTransactionManager transactionManager) {
        this.allergies = allergies;
        this.links = links;
        this.reads = reads;
        this.accessLog = accessLog;
        this.snapshot = new TransactionTemplate(transactionManager);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** In the order the home page lists the clinics: by name, then id. */
    @PreAuthorize("hasRole('PATIENT')")
    public List<PortalAllergiesResponse> list(long accountId) {
        reads.spendOneRead(accountId);
        return snapshot.execute(tx -> {
            accessLog.recordPatientAccess(AuditAction.PORTAL_VIEW_ALLERGIES, accountId,
                    links.findActiveFiles(accountId));
            return allergies.findMine(accountId).stream()
                    .collect(Collectors.groupingBy(PortalAllergyRow::getFacilityId)).values().stream()
                    .sorted(Comparator.comparing((List<PortalAllergyRow> rows) -> rows.getFirst().getClinic())
                            .thenComparing(rows -> rows.getFirst().getFacilityId()))
                    .map(PortalAllergyService::clinic)
                    .toList();
        });
    }

    private static PortalAllergiesResponse clinic(List<PortalAllergyRow> rows) {
        AllergyPicture<PortalAllergyRow> picture = AllergyPicture.of(
                rows.stream().filter(row -> row.getId() != null).toList(), SHAPE);
        return new PortalAllergiesResponse(rows.getFirst().getClinic(), picture.state(),
                picture.allergies().stream()
                        .map(row -> new Line(row.getSubstance(), row.getReaction(), recordedAt(row))).toList(),
                picture.noneKnown() == null ? null : recordedAt(picture.noneKnown()));
    }

    private static OffsetDateTime recordedAt(PortalAllergyRow row) {
        return row.getRecordedAt().atOffset(ZoneOffset.UTC);
    }
}
