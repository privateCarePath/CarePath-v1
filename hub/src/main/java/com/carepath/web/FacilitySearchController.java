package com.carepath.web;

import java.util.List;

import jakarta.validation.Valid;

import com.carepath.service.FacilitySearchService;
import com.carepath.web.dto.FacilitySearchRequest;
import com.carepath.web.dto.FacilitySearchResult;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public facility search for the login form (legacy FacilityController). Rate limited per IP. */
@RestController
@RequestMapping("/api/v1/facilities")
public class FacilitySearchController {

    private final FacilitySearchService facilitySearchService;

    public FacilitySearchController(FacilitySearchService facilitySearchService) {
        this.facilitySearchService = facilitySearchService;
    }

    @PostMapping("/search")
    public List<FacilitySearchResult> search(@Valid @RequestBody FacilitySearchRequest request) {
        return facilitySearchService.search(request);
    }
}
