package com.carepath.web;

import jakarta.validation.Valid;

import com.carepath.service.PlatformAuthService;
import com.carepath.web.dto.PlatformAdminAuthResponse;
import com.carepath.web.dto.PlatformAdminLoginRequest;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Platform sign-in: the platform chain's one public route. */
@RestController
@RequestMapping("/api/v1/platform/auth")
public class PlatformAuthController {

    private final PlatformAuthService platformAuthService;

    public PlatformAuthController(PlatformAuthService platformAuthService) {
        this.platformAuthService = platformAuthService;
    }

    @PostMapping("/login")
    public PlatformAdminAuthResponse login(@Valid @RequestBody PlatformAdminLoginRequest request) {
        return platformAuthService.login(request.email(), request.password());
    }
}
