package com.carepath.web;

import java.time.LocalDate;

import com.carepath.audit.AccessLogReader;
import com.carepath.web.dto.AccessLogPage;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The clinic administrator reads who opened or changed a patient's file, by the file's number. */
@RestController
@RequestMapping("/api/v1/clinic/access-log")
public class ClinicAccessLogController {

    private final AccessLogReader reader;

    public ClinicAccessLogController(AccessLogReader reader) {
        this.reader = reader;
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping
    public AccessLogPage accessLog(@RequestParam(name = "file_no") long fileNo,
                                   @RequestParam(name = "day", required = false) LocalDate day,
                                   @RequestParam(name = "everything", defaultValue = "false") boolean everything,
                                   @RequestParam(name = "cursor", required = false) String cursor,
                                   @RequestParam(name = "size", required = false) Integer size) {
        return reader.page(fileNo, day, everything, cursor, size);
    }
}
