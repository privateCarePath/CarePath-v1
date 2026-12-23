package com.carepath.web.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * One patient's file details. Never carries the national ID: a national-ID patient
 * shows only what was decoded from it (birth date, sex, birth-governorate code). A file
 * without an ID (identifier type NONE) shows what staff know: name, mobile, sex and
 * description are absent when they don't.
 */
public record PatientResponse(
        Long id,
        Long fileNo,
        String fullName,
        String identifierType,
        String passportNumber,
        LocalDate birthDate,
        Integer age,
        String gender,
        String birthGovernorate,
        String phone,
        String address,
        String governorate,
        String occupation,
        String maritalStatus,
        String emergencyContactName,
        String emergencyContactPhone,
        String emergencyContactRelation,
        String bloodType,
        String description,
        OffsetDateTime createdAt) {

    @Override
    public String toString() {
        return "PatientResponse[id=" + id + ", fileNo=" + fileNo + "]";
    }
}
