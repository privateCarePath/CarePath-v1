package com.carepath.service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import com.carepath.config.AppProperties;
import com.carepath.domain.InviteToken;
import com.carepath.domain.LinkPurpose;
import com.carepath.repository.InviteTokenRepository;
import com.carepath.security.CarePathSecurityProperties;
import com.carepath.security.Tokens;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issues invites (D14). There is no email provider: the link goes back to the
 * inviting admin once, and {@link EmailNotifier#sendInvite} is called so a real
 * provider can deliver it later. The link carries the token in the URL
 * <em>fragment</em>, which browsers never send to a server (AUTH-R14); only its
 * SHA-256 is stored, and issuing a new invite closes the user's previous one.
 */
@Service
@EnableConfigurationProperties(AppProperties.class)
public class InviteService {

    private final InviteTokenRepository invites;
    private final CarePathSecurityProperties security;
    private final AppProperties app;
    private final EmailNotifier emailNotifier;
    private final NotificationDispatcher notifications;

    public InviteService(InviteTokenRepository invites, CarePathSecurityProperties security, AppProperties app,
                         EmailNotifier emailNotifier, NotificationDispatcher notifications) {
        if (app.getBaseUrl() == null || app.getBaseUrl().isBlank()) {
            // ${APP_BASE_URL:} resolves to "", which would make a relative link (A0 carry).
            throw new IllegalStateException("carepath.app.base-url (APP_BASE_URL) must be set");
        }
        this.invites = invites;
        this.security = security;
        this.app = app;
        this.emailNotifier = emailNotifier;
        this.notifications = notifications;
    }

    /** An invite to join the clinic. {@code issuedBy} is the administrator's login, null for the operator. */
    @Transactional
    public IssuedInvite issue(long facilityId, long userId, Long issuedBy) {
        IssuedInvite link = issue(facilityId, userId, issuedBy, LinkPurpose.INVITE, "/invite", security.getInviteTtl());
        notifications.afterCommit("staff invite for user #" + userId,
                () -> emailNotifier.sendInvite(userId, facilityId, link.inviteUrl()));
        return link;
    }

    /** A link to set a new password, for someone who works here (STP-5). */
    @Transactional
    public IssuedInvite issuePasswordLink(long facilityId, long userId, long issuedBy) {
        IssuedInvite link = issue(facilityId, userId, issuedBy, LinkPurpose.PASSWORD, "/new-password",
                security.getPasswordLinkTtl());
        notifications.afterCommit("password link for user #" + userId,
                () -> emailNotifier.sendPasswordLink(userId, facilityId, link.inviteUrl()));
        return link;
    }

    /** One open link per login, of either kind: a new one closes the last. */
    private IssuedInvite issue(long facilityId, long userId, Long issuedBy, LinkPurpose purpose, String page,
                               Duration ttl) {
        OffsetDateTime now = OffsetDateTime.now();
        invites.supersedeOpen(userId, now);
        String raw = Tokens.newOpaqueToken();
        InviteToken invite = new InviteToken();
        invite.setFacilityId(facilityId);
        invite.setUserId(userId);
        invite.setTokenHash(Tokens.sha256Hex(raw));
        invite.setExpiresAt(now.plus(ttl));
        invite.setPurpose(purpose);
        invite.setIssuedBy(issuedBy);
        invites.save(invite);

        String url = stripTrailingSlash(app.getBaseUrl()) + page + "#token=" + raw;
        return new IssuedInvite(url, invite.getExpiresAt());
    }

    /**
     * Gives every open invite of the facility at least a full invite lifetime from
     * now (the clinic was just verified). Their staff could not accept while the
     * clinic was PENDING, so the review's wait must not use up their links. A password
     * link keeps its day.
     */
    @Transactional
    public int extendOpen(long facilityId) {
        return invites.extendOpen(facilityId, OffsetDateTime.now().plus(security.getInviteTtl()));
    }

    /**
     * When each user's open invite in this facility runs out. A user with no open
     * invite (accepted, superseded or cancelled) is missing from the map; an
     * expired one is present with a past time.
     */
    @Transactional(readOnly = true)
    public Map<Long, OffsetDateTime> openInviteExpiries(long facilityId,
                                                                           Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, OffsetDateTime> expiries = new HashMap<>();
        for (var token : invites.findOpen(facilityId, userIds)) {
            expiries.merge(token.getUserId(), token.getExpiresAt(), (a, b) -> a.isAfter(b) ? a : b);
        }
        return expiries;
    }

    /** Closes the user's open invite (cancel). */
    @Transactional
    public void supersede(long userId) {
        invites.supersedeOpen(userId, OffsetDateTime.now());
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
