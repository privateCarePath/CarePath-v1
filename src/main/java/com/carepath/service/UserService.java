package com.carepath.service;

import com.carepath.repository.AppUserRepository;
import com.carepath.web.dto.UserProfileResponse;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Staff credentials. A1 ports {@code get}; legacy {@code invite} returns in A2
 * with the invite token. The repository is tenant-filtered, so another
 * facility's user is not found (404).
 */
@Service
public class UserService {

    private final AppUserRepository users;

    public UserService(AppUserRepository users) {
        this.users = users;
    }

    @PreAuthorize("isAuthenticated()")
    @Transactional(readOnly = true)
    public UserProfileResponse getUser(long id) {
        return users.findById(id)
                .map(UserProfileResponse::from)
                .orElseThrow(() -> new DomainException(DomainError.USER_NOT_FOUND));
    }
}
