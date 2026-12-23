package com.carepath.web.dto;

/** A patient in a list (search, duplicate warning): the mobile's last four digits only. A file without an ID may have no name. */
public record PatientSummary(Long id, Long fileNo, String fullName, Integer age, String gender, String phoneLast4,
                             String identifierType) {

    @Override
    public String toString() {
        return "PatientSummary[id=" + id + ", fileNo=" + fileNo + "]";
    }
}
