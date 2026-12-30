package com.carepath.web;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;

import com.carepath.appointment.AppointmentService;
import com.carepath.web.dto.AppointmentDayResponse;
import com.carepath.web.dto.AppointmentDoctorResponse;
import com.carepath.web.dto.AppointmentResponse;
import com.carepath.web.dto.AppointmentStatusRequest;
import com.carepath.web.dto.ArrivalRequest;
import com.carepath.web.dto.BookAppointmentRequest;
import com.carepath.web.dto.CallNextRequest;
import com.carepath.web.dto.MoveAppointmentRequest;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The clinic's appointments. Authorization is on the {@link AppointmentService} methods and restated here so the
 * rule is visible where the route is declared; the two must agree. Whose list a caller may see is the service's to say.
 */
@RestController
@RequestMapping("/api/v1/appointments")
public class AppointmentController {

    private final AppointmentService appointments;

    public AppointmentController(AppointmentService appointments) {
        this.appointments = appointments;
    }

    /** The doctors whose lists the caller may open: every one, or for a doctor only themselves. */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @GetMapping("/doctors")
    public List<AppointmentDoctorResponse> doctors() {
        return appointments.doctors();
    }

    /** One doctor's day, today without a {@code day}. Audited once for each patient, caller and day. */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @GetMapping
    public AppointmentDayResponse day(@RequestParam(name = "doctor_id") long doctorId,
                                      @RequestParam(name = "day", required = false) LocalDate day) {
        return appointments.day(doctorId, day);
    }

    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AppointmentResponse book(@Valid @RequestBody BookAppointmentRequest request) {
        return appointments.book(request);
    }

    /** A patient who is here now, booked or not: onto today's list, waiting. */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @PostMapping("/arrivals")
    public AppointmentResponse arrive(@Valid @RequestBody ArrivalRequest request) {
        return appointments.arrive(request);
    }

    /** The doctor's next patient goes in. */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @PostMapping("/call-next")
    public AppointmentResponse callNext(@Valid @RequestBody CallNextRequest request) {
        return appointments.callNext(request);
    }

    /** The next step, or a step back. Refused if somebody changed the appointment since the caller read it. */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @PostMapping("/{id}/status")
    public AppointmentResponse step(@PathVariable("id") long id, @Valid @RequestBody AppointmentStatusRequest request) {
        return appointments.step(id, request);
    }

    /** To another day, doctor or time. */
    @PreAuthorize("hasAnyRole('DOCTOR','NURSE','RECEPTIONIST')")
    @PostMapping("/{id}/move")
    public AppointmentResponse move(@PathVariable("id") long id, @Valid @RequestBody MoveAppointmentRequest request) {
        return appointments.move(id, request);
    }
}
