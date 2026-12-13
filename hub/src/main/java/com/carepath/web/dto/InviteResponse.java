package com.carepath.web.dto;

import java.time.OffsetDateTime;

/**
 * The invite link, returned exactly once with {@code Cache-Control: no-store}
 * (D14). Legacy returned the raw token; the link carries it in its fragment.
 */
public record InviteResponse(Long userId, Long staffRoleId, String inviteUrl, OffsetDateTime expiresAt) {

    @Override
    public String toString() {
        return "InviteResponse[userId=" + userId + ", staffRoleId=" + staffRoleId + ", inviteUrl=[REDACTED]]";
    }
}
