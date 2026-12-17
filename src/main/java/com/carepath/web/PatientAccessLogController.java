package com.carepath.web;

import com.carepath.audit.AccessLogReader;
import com.carepath.web.dto.AccessLogPage;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The clinic administrator reads who opened or changed a patient's file. */
@RestController
@RequestMapping("/api/v1/patients")
public class PatientAccessLogController {

    private final AccessLogReader reader;

    public PatientAccessLogController(AccessLogReader reader) {
        this.reader = reader;
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/{id}/access-log")
    public AccessLogPage accessLog(@PathVariable("id") long id,
                                   @RequestParam(name = "cursor", required = false) String cursor,
                                   @RequestParam(name = "size", required = false) Integer size) {
        return reader.page(id, cursor, size);
    }
}
