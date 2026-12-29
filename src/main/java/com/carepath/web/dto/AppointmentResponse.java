package com.carepath.web.dto;

import java.time.LocalDate;
import java.time.LocalTime;

import com.carepath.appointment.AppointmentStatus;

import com.fasterxml.jackson.annotation.JsonFormat;

/**
 * One line of a doctor's day. With a file: its id, number and name (none while the patient is unidentified), and
 * the mobile's last four digits. Without one: the name and the whole mobile, since nobody could call them otherwise.
 * A change names the {@code version} it saw.
 */
public record AppointmentResponse(long id, long doctorId, LocalDate day, int number,
                                  @JsonFormat(pattern = "HH:mm") LocalTime time, AppointmentStatus status,
                                  Long patientId, Long fileNo, String fullName, String phone, String phoneLast4,
                                  String note, int version) {

    @Override
    public String toString() {
        return "AppointmentResponse[id=" + id + ", status=" + status + "]";
    }
}
