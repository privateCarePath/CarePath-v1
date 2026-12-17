package com.carepath.web;

import java.net.URI;

import jakarta.validation.Valid;

import com.carepath.patient.DuplicatePatientException;
import com.carepath.patient.PatientService;
import com.carepath.web.dto.LookupPatientRequest;
import com.carepath.web.dto.PatientResponse;
import com.carepath.web.dto.PatientSearchResponse;
import com.carepath.web.dto.PatientSummary;
import com.carepath.web.dto.RegisterPatientRequest;
import com.carepath.web.dto.UpdatePatientRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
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
        PatientResponse created;
        try {
            created = patientService.register(request);
        } catch (DuplicatePatientException refused) {
            patientService.recordShown(refused);
            throw refused;
        }
        return ResponseEntity.created(URI.create("/api/v1/patients/" + created.id())).body(created);
    }

    /** By national ID, in the body so the number never reaches a URL or an access log. */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @PostMapping("/lookup")
    public PatientSummary lookup(@Valid @RequestBody LookupPatientRequest request) {
        return patientService.lookup(request.nationalId());
    }

    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @GetMapping("/search")
    public PatientSearchResponse search(@RequestParam(name = "q", required = false) String q,
                                        @RequestParam(name = "phone", required = false) String phone,
                                        @RequestParam(name = "birth_date", required = false) String birthDate,
                                        @RequestParam(name = "gender", required = false) String gender,
                                        @RequestParam(name = "file_no", required = false) String fileNo) {
        return patientService.search(q, phone, birthDate, gender, fileNo);
    }

    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @GetMapping("/{id}")
    public PatientResponse profile(@PathVariable("id") long id) {
        return patientService.profile(id);
    }

    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @PatchMapping("/{id}")
    public PatientResponse update(@PathVariable("id") long id, @Valid @RequestBody UpdatePatientRequest request) {
        return patientService.update(id, request);
    }
}
