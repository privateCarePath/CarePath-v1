package com.carepath.web;

import com.carepath.patient.PatientLinkService;
import com.carepath.web.dto.LinkPatientRequest;
import com.carepath.web.dto.PatientResponse;

import jakarta.validation.Valid;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A doctor links a file without an ID to the patient's own file, or undoes it. Both answer with that file. */
@RestController
@RequestMapping("/api/v1/patients/{id}")
public class PatientLinkController {

    private final PatientLinkService links;

    public PatientLinkController(PatientLinkService links) {
        this.links = links;
    }

    @PreAuthorize("hasRole('DOCTOR')")
    @PostMapping("/link")
    public PatientResponse link(@PathVariable("id") long id, @Valid @RequestBody LinkPatientRequest request) {
        return links.link(id, request.mainPatientId());
    }

    @PreAuthorize("hasRole('DOCTOR')")
    @PostMapping("/unlink")
    public PatientResponse unlink(@PathVariable("id") long id) {
        return links.unlink(id);
    }
}
