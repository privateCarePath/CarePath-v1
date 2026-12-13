package com.carepath.service;

/**
 * A refresh was refused. Its own type so {@code RefreshTokenService.refresh} can
 * name it in {@code noRollbackFor}: a replay's family revocation must commit even
 * though the request is refused (AUTH-R20).
 */
public class InvalidRefreshTokenException extends DomainException {

    public InvalidRefreshTokenException() {
        super(DomainError.INVALID_REFRESH_TOKEN);
    }
}
