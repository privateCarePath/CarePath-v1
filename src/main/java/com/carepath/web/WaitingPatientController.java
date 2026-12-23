package com.carepath.web;

import java.net.URI;

import com.carepath.patient.DuplicatePatientException;
import com.carepath.patient.PatientService;
import com.carepath.patient.WaitingPatientService;
import com.carepath.web.dto.AddIdentityRequest;
import com.carepath.web.dto.OpenWithoutIdRequest;
import com.carepath.web.dto.PatientResponse;
import com.carepath.web.dto.WaitingPatientPage;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Files of patients whose ID isn't known yet. */
@RestController
@RequestMapping("/api/v1/patients")
public class WaitingPatientController {

    private final WaitingPatientService waiting;
    private final PatientService patients;

    public WaitingPatientController(WaitingPatientService waiting, PatientService patients) {
        this.waiting = waiting;
        this.patients = patients;
    }

    /** Opens a file with whatever is known about the patient, which may be nothing. */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE')")
    @PostMapping("/without-id")
    public ResponseEntity<PatientResponse> open(@Valid @RequestBody OpenWithoutIdRequest request) {
        PatientResponse opened;
        try {
            opened = waiting.open(request);
        } catch (DuplicatePatientException refused) {
            patients.recordShown(refused);
            throw refused;
        }
        return ResponseEntity.created(URI.create("/api/v1/patients/" + opened.id())).body(opened);
    }

    /** Adds the ID, the name and the mobile to a file that was opened without an ID. */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @PostMapping("/{id}/identity")
    public PatientResponse addIdentity(@PathVariable("id") long id, @Valid @RequestBody AddIdentityRequest request) {
        try {
            return waiting.addIdentity(id, request);
        } catch (DuplicatePatientException refused) {
            patients.recordShown(refused);
            throw refused;
        }
    }

    /** The files that still wait for an ID, newest first. */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @GetMapping("/without-id")
    public WaitingPatientPage list(@RequestParam(name = "cursor", required = false) String cursor,
                                   @RequestParam(name = "size", required = false) Integer size) {
        return waiting.waiting(cursor, size);
    }
}
