package com.carepath.web.dto;

import java.time.OffsetDateTime;

/** A file that waits for its patient's ID. The name, sex and description are absent when unknown. */
public record WaitingPatient(Long id, Long fileNo, String fullName, String gender, String description,
                             OffsetDateTime createdAt) {

    @Override
    public String toString() {
        return "WaitingPatient[id=" + id + ", fileNo=" + fileNo + "]";
    }
}
