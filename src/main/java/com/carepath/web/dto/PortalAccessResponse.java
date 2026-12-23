package com.carepath.web.dto;

import java.time.OffsetDateTime;

/**
 * A patient's identity badge, and their portal access at this clinic only: {@code NONE},
 * {@code SETUP_LINK_GIVEN} (also once that link has expired) or {@code LINKED}. Says nothing
 * about an account or a link at another clinic. {@code cardCheckedUntil} is when this clinic's last
 * card check stops being good for a doctor to give the link; absent when there is none.
 */
public record PortalAccessResponse(boolean identityVerified, OffsetDateTime identityVerifiedAt,
                                   String identityVerifiedClinic, String access,
                                   OffsetDateTime setupLinkExpiresAt, OffsetDateTime cardCheckedUntil) {
}
