package com.carepath.portal;

import java.util.Comparator;
import java.util.List;

import com.carepath.domain.Facility;
import com.carepath.domain.Person;
import com.carepath.repository.FacilityRepository;
import com.carepath.repository.PatientAccountLinkRepository;
import com.carepath.repository.PatientAccountRepository;
import com.carepath.repository.PersonRepository;
import com.carepath.service.DomainError;
import com.carepath.service.DomainException;
import com.carepath.service.IdentityVerificationService;
import com.carepath.service.VerificationStatus;
import com.carepath.web.dto.PortalProfileResponse;
import com.carepath.web.dto.PortalProfileResponse.LinkedClinic;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a signed-in patient sees on the portal home (POR-8). No tenant is bound: everything is
 * reached from the account, through its active links. A suspended clinic stays listed, because the
 * history there is the patient's (POR-12).
 */
@Service
public class PortalProfileService {

    private final PatientAccountRepository accounts;
    private final PatientAccountLinkRepository links;
    private final PersonRepository persons;
    private final FacilityRepository facilities;
    private final IdentityVerificationService identity;

    public PortalProfileService(PatientAccountRepository accounts, PatientAccountLinkRepository links,
                                PersonRepository persons, FacilityRepository facilities,
                                IdentityVerificationService identity) {
        this.accounts = accounts;
        this.links = links;
        this.persons = persons;
        this.facilities = facilities;
        this.identity = identity;
    }

    @PreAuthorize("hasRole('PATIENT')")
    @Transactional(readOnly = true)
    public PortalProfileResponse me(long accountId) {
        PatientAccount account = accounts.findById(accountId)
                .orElseThrow(() -> new DomainException(DomainError.INVALID_CREDENTIALS));
        Person person = persons.findById(account.getPersonId()).orElseThrow();

        List<Long> clinicIds = links.findByPatientAccountIdAndUnlinkedAtIsNull(accountId).stream()
                .map(PatientAccountLink::getFacilityId).distinct().toList();
        List<LinkedClinic> clinics = facilities.findAllById(clinicIds).stream()
                .map(f -> new LinkedClinic(f.getId(), f.getName()))
                .sorted(Comparator.comparing(LinkedClinic::name).thenComparing(LinkedClinic::id))
                .toList();

        VerificationStatus verified = identity.status(person.getId());
        String verifiedClinic = verified.facilityId() == null ? null
                : facilities.findById(verified.facilityId()).map(Facility::getName).orElse(null);
        return new PortalProfileResponse(person.getFullName(), account.getEmail(), verified.verified(), verified.at(),
                verifiedClinic, clinics);
    }
}
