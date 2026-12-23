package com.carepath.web;

import com.carepath.review.DisputeReportService;
import com.carepath.web.dto.DisputeCount;
import com.carepath.web.dto.DisputePage;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The clinic administrator reads the patients' reports. Answering one is on {@link VisitController}. */
@RestController
@RequestMapping("/api/v1/clinic/disputes")
public class ClinicReportController {

    private final DisputeReportService reports;

    public ClinicReportController(DisputeReportService reports) {
        this.reports = reports;
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping
    public DisputePage list(@RequestParam(name = "unanswered", defaultValue = "true") boolean unanswered,
                            @RequestParam(name = "cursor", required = false) String cursor,
                            @RequestParam(name = "size", required = false) Integer size) {
        return reports.page(unanswered, cursor, size);
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/count")
    public DisputeCount count() {
        return reports.count();
    }
}
