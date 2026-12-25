package com.carepath.web;

import com.carepath.licence.MyLicenceService;
import com.carepath.web.dto.MyLicenceResponse;
import com.carepath.web.dto.SendLicenceRequest;

import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in doctor's own syndicate licence. The answers hold its number, so nothing keeps them. */
@RestController
@RequestMapping("/api/v1/me/licence")
public class MyLicenceController {

    private final MyLicenceService licences;

    public MyLicenceController(MyLicenceService licences) {
        this.licences = licences;
    }

    @PreAuthorize("hasRole('DOCTOR')")
    @GetMapping
    public ResponseEntity<MyLicenceResponse> mine() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(licences.mine());
    }

    @PreAuthorize("hasRole('DOCTOR')")
    @PutMapping
    public ResponseEntity<MyLicenceResponse> send(@Valid @RequestBody SendLicenceRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(licences.send(request.syndicate(), request.number()));
    }
}
