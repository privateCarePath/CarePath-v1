package com.carepath.web;

import com.carepath.service.MyAccountService;
import com.carepath.web.dto.MyProfileResponse;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in staff member's own account. Whose it is comes from the session, never from the request. */
@RestController
@RequestMapping("/api/v1/me")
public class MyAccountController {

    private final MyAccountService myAccount;

    public MyAccountController(MyAccountService myAccount) {
        this.myAccount = myAccount;
    }

    @PreAuthorize("hasAnyRole('ADMIN','DOCTOR','NURSE','RECEPTIONIST')")
    @GetMapping("/profile")
    public MyProfileResponse profile() {
        return myAccount.profile();
    }
}
