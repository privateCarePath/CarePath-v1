package com.carepath.web;

import jakarta.validation.Valid;

import com.carepath.allergy.AllergyService;
import com.carepath.web.dto.AddAllergyRequest;
import com.carepath.web.dto.AllergyListResponse;
import com.carepath.web.dto.CorrectAllergyRequest;
import com.carepath.web.dto.RemoveAllergyRequest;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * A patient's allergies. Authorization is on the {@link AllergyService} methods and restated here so the rule is
 * visible where the route is declared; the two must agree. Every change answers with the whole new list.
 */
@RestController
@RequestMapping("/api/v1")
public class AllergyController {

    private final AllergyService allergies;

    public AllergyController(AllergyService allergies) {
        this.allergies = allergies;
    }

    /** What stands, and what was written before. Audited. */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE')")
    @GetMapping("/patients/{patientId}/allergies")
    public AllergyListResponse list(@PathVariable("patientId") long patientId) {
        return allergies.list(patientId);
    }

    @PreAuthorize("hasAnyRole('DOCTOR','NURSE')")
    @PostMapping("/patients/{patientId}/allergies")
    @ResponseStatus(HttpStatus.CREATED)
    public AllergyListResponse add(@PathVariable("patientId") long patientId,
                                   @Valid @RequestBody AddAllergyRequest request) {
        return allergies.add(patientId, request.substance(), request.reaction());
    }

    /** The patient was asked, and knows of no allergy. Refused while one is listed. */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE')")
    @PostMapping("/patients/{patientId}/allergies/none-known")
    public AllergyListResponse noneKnown(@PathVariable("patientId") long patientId) {
        return allergies.noneKnown(patientId);
    }

    /** Writes a new line in the place of the one at {id}, which stays among the earlier entries. */
    @PreAuthorize("hasRole('DOCTOR')")
    @PostMapping("/allergies/{id}/correct")
    @ResponseStatus(HttpStatus.CREATED)
    public AllergyListResponse correct(@PathVariable("id") long id, @Valid @RequestBody CorrectAllergyRequest request) {
        return allergies.correct(id, request.substance(), request.reaction(), request.reason());
    }

    /** Takes a line off the list, a "none known" too. It stays among the earlier entries. */
    @PreAuthorize("hasRole('DOCTOR')")
    @PostMapping("/allergies/{id}/remove")
    public AllergyListResponse remove(@PathVariable("id") long id, @Valid @RequestBody RemoveAllergyRequest request) {
        return allergies.remove(id, request.reason());
    }
}
