package com.carepath.web;

import java.net.URI;

import jakarta.validation.Valid;

import com.carepath.patient.PatientService;
import com.carepath.web.dto.PatientResponse;
import com.carepath.web.dto.RegisterPatientRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Patients of the signed-in clinic, for its clinical and front-desk staff (A4). */
@RestController
@RequestMapping("/api/v1/patients")
public class PatientController {

    private final PatientService patientService;

    public PatientController(PatientService patientService) {
        this.patientService = patientService;
    }

    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @PostMapping
    public ResponseEntity<PatientResponse> register(@Valid @RequestBody RegisterPatientRequest request) {
        PatientResponse created = patientService.register(request);
        return ResponseEntity.created(URI.create("/api/v1/patients/" + created.id())).body(created);
    }
}
