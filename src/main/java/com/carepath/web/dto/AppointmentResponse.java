package com.carepath.web.dto;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;

import com.carepath.appointment.AppointmentStatus;

import com.fasterxml.jackson.annotation.JsonFormat;

/**
 * One line of a doctor's day. With a file: its id, number and name (none while the patient is unidentified), and
 * the mobile's last four digits. Without one: the name and the whole mobile, since nobody could call them otherwise.
 * A change names the {@code version} it saw. The times are when the patient arrived, was called and was finished,
 * left or was called off: none before that, or if it isn't known. {@code withoutVisit} is only for the doctor whose list it is.
 */
public record AppointmentResponse(long id, long doctorId, LocalDate day, int number,
                                  @JsonFormat(pattern = "HH:mm") LocalTime time, AppointmentStatus status,
                                  Long patientId, Long fileNo, String fullName, String phone, String phoneLast4,
                                  String note, int version, OffsetDateTime arrivedAt, OffsetDateTime calledAt,
                                  OffsetDateTime endedAt, Boolean withoutVisit) {

    @Override
    public String toString() {
        return "AppointmentResponse[id=" + id + ", status=" + status + "]";
    }
}
