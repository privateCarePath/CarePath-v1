package com.carepath.web;

import com.carepath.service.UserService;
import com.carepath.web.dto.UserProfileResponse;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Staff credentials. {@code POST /invite} returns in A2. */
@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @PreAuthorize("isAuthenticated()")
    @GetMapping("/{id}")
    public UserProfileResponse getUser(@PathVariable("id") long id) {
        return userService.getUser(id);
    }
}
