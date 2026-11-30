package com.carepath.web;

import com.carepath.service.UserService;
import jakarta.validation.Valid;

import com.carepath.web.dto.InviteRequest;
import com.carepath.web.dto.InviteResponse;
import com.carepath.web.dto.UserProfileResponse;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Staff credentials and invites. Invite responses are {@code no-store}: the link is shown once (D14). */
@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/invite")
    public ResponseEntity<InviteResponse> invite(@Valid @RequestBody InviteRequest request) {
        return created(userService.invite(request));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/{id}/invite")
    public ResponseEntity<InviteResponse> reinvite(@PathVariable("id") long id) {
        return created(userService.reinvite(id));
    }

    private static ResponseEntity<InviteResponse> created(InviteResponse body) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(body);
    }

    @PreAuthorize("isAuthenticated()")
    @GetMapping("/{id}")
    public UserProfileResponse getUser(@PathVariable("id") long id) {
        return userService.getUser(id);
    }
}
