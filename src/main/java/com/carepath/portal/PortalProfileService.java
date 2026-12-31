package com.carepath.portal;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.carepath.repository.FacilityRepository;
import com.carepath.repository.PatientAccountLinkRepository;
import com.carepath.repository.PatientAccountRepository;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.IdentityVerificationService;
import com.carepath.service.VerificationStatus;
import com.carepath.share.RecordSharing;
import com.carepath.web.dto.PortalProfileResponse;
import com.carepath.web.dto.PortalProfileResponse.LinkedClinic;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a signed-in patient sees on the portal home (POR-8). No tenant is bound: everything is
 * reached from the account, through its active links. A suspended clinic stays listed, because the
 * history there is the patient's (POR-12). Nothing here comes from a clinic that isn't linked:
 * not its name, and not the name it wrote for the patient.
 */
@Service
public class PortalProfileService {

    private final PatientAccountRepository accounts;
    private final PatientAccountLinkRepository links;
    private final FacilityRepository facilities;
    private final IdentityVerificationService identity;
    private final RecordSharing sharing;

    public PortalProfileService(PatientAccountRepository accounts, PatientAccountLinkRepository links,
                                FacilityRepository facilities,
                                IdentityVerificationService identity, RecordSharing sharing) {
        this.accounts = accounts;
        this.links = links;
        this.facilities = facilities;
        this.identity = identity;
        this.sharing = sharing;
    }

    @PreAuthorize("hasRole('PATIENT')")
    @Transactional(readOnly = true)
    public PortalProfileResponse me(long accountId) {
        PatientAccount account = accounts.findById(accountId)
                .orElseThrow(() -> new DomainException(DomainError.INVALID_CREDENTIALS));
        List<Long> clinicIds = links.findByPatientAccountIdAndUnlinkedAtIsNull(accountId).stream()
                .map(PatientAccountLink::getFacilityId).distinct().toList();
        List<LinkedClinic> clinics = facilities.findAllById(clinicIds).stream()
                .map(f -> new LinkedClinic(f.getId(), f.getName()))
                .sorted(Comparator.comparing(LinkedClinic::name).thenComparing(LinkedClinic::id))
                .toList();

        VerificationStatus verified = identity.status(account.getPersonId());
        Optional<LinkedClinic> checkedAt = clinics.stream().filter(c -> Objects.equals(c.id(), verified.facilityId())).findFirst();
        return new PortalProfileResponse(links.findPatientName(accountId).orElse(null), account.getEmail(),
                verified.verified(), checkedAt.isPresent() ? verified.at() : null,
                checkedAt.map(LinkedClinic::name).orElse(null), clinics, sharing.isOff() ? null : true);
    }
}
