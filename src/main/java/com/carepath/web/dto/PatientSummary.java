package com.carepath.web.dto;

/** A patient in a list (search, duplicate warning): the mobile's last four digits only. */
public record PatientSummary(Long id, Long fileNo, String fullName, Integer age, String gender, String phoneLast4) {

    @Override
    public String toString() {
        return "PatientSummary[id=" + id + ", fileNo=" + fileNo + "]";
    }
}
