package com.carepath.web.dto;

import java.util.List;

import com.carepath.licence.DoctorCheck;

import jakarta.validation.constraints.Size;

/** The checks the operator made. Both are needed, or {@code LICENCE_CHECKS_REQUIRED}. */
public record VerifyDoctorRequest(@Size(max = 10) List<DoctorCheck> checks) {
}
