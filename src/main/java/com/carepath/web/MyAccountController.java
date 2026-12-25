package com.carepath.web;

import com.carepath.service.EmailConfirmationService;
import com.carepath.service.MyAccountService;
import com.carepath.web.dto.ConfirmEmailRequest;
import com.carepath.web.dto.MyProfileResponse;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in staff member's own account. Whose it is comes from the session, never from the request. */
@RestController
@RequestMapping("/api/v1/me")
public class MyAccountController {

    private final MyAccountService myAccount;
    private final EmailConfirmationService emailConfirmation;

    public MyAccountController(MyAccountService myAccount, EmailConfirmationService emailConfirmation) {
        this.myAccount = myAccount;
        this.emailConfirmation = emailConfirmation;
    }

    /** Sends a code to the caller's own email (SER-2). */
    @PreAuthorize("hasAnyRole('ADMIN','DOCTOR','NURSE','RECEPTIONIST')")
    @PostMapping("/email-code")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void sendEmailCode() {
        emailConfirmation.sendCode();
    }

    @PreAuthorize("hasAnyRole('ADMIN','DOCTOR','NURSE','RECEPTIONIST')")
    @PostMapping("/email-code/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirmEmail(@Valid @RequestBody ConfirmEmailRequest request) {
        emailConfirmation.confirm(request.code());
    }

    @PreAuthorize("hasAnyRole('ADMIN','DOCTOR','NURSE','RECEPTIONIST')")
    @GetMapping("/profile")
    public MyProfileResponse profile() {
        return myAccount.profile();
    }
}
