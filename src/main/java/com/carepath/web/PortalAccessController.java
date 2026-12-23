package com.carepath.web;

import com.carepath.portal.PortalAccessService;
import com.carepath.web.dto.GivePortalAccessRequest;
import com.carepath.web.dto.GivePortalAccessResponse;
import com.carepath.web.dto.PortalAccessResponse;
import com.carepath.web.dto.RemovePortalAccessRequest;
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

    /** The setup link is in this response and nowhere else, so nothing may cache it. */
    @PreAuthorize("hasAnyRole('RECEPTIONIST','ADMIN')")
    @PostMapping
    public ResponseEntity<GivePortalAccessResponse> give(@PathVariable("id") long id,
                                                         @Valid @RequestBody GivePortalAccessRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(portalAccess.give(id, request.nationalId(), request.accountChoice()));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/unlink")
    public PortalAccessResponse remove(@PathVariable("id") long id,
                                       @Valid @RequestBody RemovePortalAccessRequest request) {
        return portalAccess.remove(id, request.reason());
    }
}
