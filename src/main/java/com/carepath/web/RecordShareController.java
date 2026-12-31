package com.carepath.web;

import com.carepath.share.OnlyWhenSharing;
import com.carepath.share.RecordShareRequestService;
import com.carepath.share.SharedRecordService;
import com.carepath.web.dto.RecordShareRequestResponse;
import com.carepath.web.dto.RecordShareStateResponse;
import com.carepath.web.dto.SharedRecordResponse;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The patient's record from other clinics, for the doctor they shared it with (D32). */
@RestController
@OnlyWhenSharing
@RequestMapping("/api/v1/patients/{patientId}/record-share")
public class RecordShareController {

    private final RecordShareRequestService requests;
    private final SharedRecordService records;

    public RecordShareController(RecordShareRequestService requests, SharedRecordService records) {
        this.requests = requests;
        this.records = records;
    }

    /** What the QR holds. Asking again ends the code before. */
    @PostMapping("/requests")
    @PreAuthorize("hasRole('DOCTOR')")
    public ResponseEntity<RecordShareRequestResponse> ask(@PathVariable("patientId") long patientId) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(requests.ask(patientId));
    }

    /** About this doctor's own request only. The same for a patient who refused and one who did nothing. */
    @GetMapping
    @PreAuthorize("hasRole('DOCTOR')")
    public ResponseEntity<RecordShareStateResponse> state(@PathVariable("patientId") long patientId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(requests.state(patientId));
    }

    /** What the patient shared, for reading only. 404 unless their share with this very doctor is open now. */
    @GetMapping("/record")
    @PreAuthorize("hasRole('DOCTOR')")
    public ResponseEntity<SharedRecordResponse> record(@PathVariable("patientId") long patientId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(records.read(patientId));
    }
}
