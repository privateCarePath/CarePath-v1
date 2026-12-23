package com.carepath.web;

import com.carepath.portal.PortalAccessService;
import com.carepath.web.dto.CardCheckRequest;
import com.carepath.web.dto.PortalAccessResponse;
import com.carepath.web.dto.RemovePortalAccessRequest;
import com.carepath.web.dto.SetupLinkResponse;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A patient's portal access at the signed-in clinic (A7). */
@RestController
@RequestMapping("/api/v1/patients/{id}/portal-access")
public class PortalAccessController {

    private final PortalAccessService portalAccess;

    public PortalAccessController(PortalAccessService portalAccess) {
        this.portalAccess = portalAccess;
    }

    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @GetMapping
    public PortalAccessResponse status(@PathVariable("id") long id) {
        return portalAccess.status(id);
    }

    /** The desk's step. Answers with the access state, never with a link. */
    @PreAuthorize("hasAnyRole('RECEPTIONIST','ADMIN')")
    @PostMapping("/card-check")
    public PortalAccessResponse checkCard(@PathVariable("id") long id, @Valid @RequestBody CardCheckRequest request) {
        return portalAccess.checkCard(id, request.nationalId());
    }

    /** The doctor's step. The link is in this response and nowhere else, so nothing may cache it. */
    @PreAuthorize("hasRole('DOCTOR')")
    @PostMapping("/setup-link")
    public ResponseEntity<SetupLinkResponse> giveLink(@PathVariable("id") long id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(portalAccess.giveLink(id));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/unlink")
    public PortalAccessResponse remove(@PathVariable("id") long id,
                                       @Valid @RequestBody RemovePortalAccessRequest request) {
        return portalAccess.remove(id, request.reason());
    }
}
