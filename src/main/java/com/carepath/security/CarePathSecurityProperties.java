package com.carepath.security;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Externalised security settings, bound from {@code carepath.security.*} (see
 * {@code application.yml}). A0 binds the CORS policy, the Cloudflare client-address
 * settings, the rate limiter's key secret and timeout, and the Turnstile switch
 * (which A0 uses only to widen the SPA shell's CSP). A1 adds the national-ID
 * pepper and encryption key. The JWT and lockout sections, and the Turnstile
 * secret, return with their consumers (A2).
 */
@ConfigurationProperties(prefix = "carepath.security")
public class CarePathSecurityProperties {

    private final Cors cors = new Cors();

    private final Cloudflare cloudflare = new Cloudflare();

    private final RateLimit rateLimit = new RateLimit();

    private final Turnstile turnstile = new Turnstile();

    private final Jwt jwt = new Jwt();

    private final Lockout lockout = new Lockout();

    private final Platform platform = new Platform();

    private final Patient patient = new Patient();

    /** How long an invite link stays valid ({@code INVITE_TTL}, D14: 72 hours). */
    private Duration inviteTtl = Duration.ofHours(72);

    public Duration getInviteTtl() {
        return inviteTtl;
    }

    public void setInviteTtl(Duration inviteTtl) {
        this.inviteTtl = inviteTtl;
    }

    /** How long a staff password link stays valid ({@code PASSWORD_LINK_TTL}, STP-5: 24 hours). */
    private Duration passwordLinkTtl = Duration.ofHours(24);

    public Duration getPasswordLinkTtl() {
        return passwordLinkTtl;
    }

    public void setPasswordLinkTtl(Duration passwordLinkTtl) {
        this.passwordLinkTtl = passwordLinkTtl;
    }

    /** How long the code that confirms a staff email works ({@code EMAIL_CODE_TTL}, SER-2: 15 minutes). */
    private Duration emailCodeTtl = Duration.ofMinutes(15);

    public Duration getEmailCodeTtl() {
        return emailCodeTtl;
    }

    public void setEmailCodeTtl(Duration emailCodeTtl) {
        this.emailCodeTtl = emailCodeTtl;
    }

    /** How long a reset link sent by email works ({@code PASSWORD_RESET_TTL}, SER-5: one hour). */
    private Duration passwordResetTtl = Duration.ofHours(1);

    public Duration getPasswordResetTtl() {
        return passwordResetTtl;
    }

    public void setPasswordResetTtl(Duration passwordResetTtl) {
        this.passwordResetTtl = passwordResetTtl;
    }

    public Lockout getLockout() {
        return lockout;
    }

    /** Sign-in lockout (AUTH-R6): legacy schedule. */
    public static class Lockout {

        private int maxFailures = 5;

        private Duration baseLockout = Duration.ofMinutes(1);

        private Duration maxLockout = Duration.ofMinutes(30);

        public int getMaxFailures() {
            return maxFailures;
        }

        public void setMaxFailures(int maxFailures) {
            this.maxFailures = maxFailures;
        }

        public Duration getBaseLockout() {
            return baseLockout;
        }

        public void setBaseLockout(Duration baseLockout) {
            this.baseLockout = baseLockout;
        }

        public Duration getMaxLockout() {
            return maxLockout;
        }

        public void setMaxLockout(Duration maxLockout) {
            this.maxLockout = maxLockout;
        }
    }

    public Platform getPlatform() {
        return platform;
    }

    /**
     * The platform operator's session (disadvantage #6): a refresh token lives at most
     * {@code refreshIdle} past its issue and never past {@code sessionMax} from sign-in.
     */
    public static class Platform {

        private Duration refreshIdle = Duration.ofMinutes(30);

        private Duration sessionMax = Duration.ofHours(8);

        public Duration getRefreshIdle() {
            return refreshIdle;
        }

        public void setRefreshIdle(Duration refreshIdle) {
            this.refreshIdle = refreshIdle;
        }

        public Duration getSessionMax() {
            return sessionMax;
        }

        public void setSessionMax(Duration sessionMax) {
            this.sessionMax = sessionMax;
        }
    }

    public Patient getPatient() {
        return patient;
    }

    /**
     * The patient's portal session (POR-7): a refresh token lives at most
     * {@code refreshIdle} past its issue and never past {@code sessionMax} from sign-in.
     */
    public static class Patient {

        private Duration refreshIdle = Duration.ofDays(14);

        private Duration sessionMax = Duration.ofDays(30);

        public Duration getRefreshIdle() {
            return refreshIdle;
        }

        public void setRefreshIdle(Duration refreshIdle) {
            this.refreshIdle = refreshIdle;
        }

        public Duration getSessionMax() {
            return sessionMax;
        }

        public void setSessionMax(Duration sessionMax) {
            this.sessionMax = sessionMax;
        }
    }

    public Jwt getJwt() {
        return jwt;
    }

    /** Access and refresh token settings (AUTH-R23). */
    public static class Jwt {

        /** {@code JWT_SECRET}: the master secret every realm key is derived from (>= 32 bytes). */
        private String secret;

        /** Access-token lifetime ({@code JWT_TTL}). */
        private Duration ttl = Duration.ofMinutes(15);

        /** Refresh-token lifetime ({@code JWT_REFRESH_TTL}). */
        private Duration refreshTtl = Duration.ofDays(30);

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        public Duration getTtl() {
            return ttl;
        }

        public void setTtl(Duration ttl) {
            this.ttl = ttl;
        }

        public Duration getRefreshTtl() {
            return refreshTtl;
        }

        public void setRefreshTtl(Duration refreshTtl) {
            this.refreshTtl = refreshTtl;
        }
    }

    /** HMAC-SHA256 key for national-ID hashes ({@code NATIONAL_ID_PEPPER}, min 32 characters). */
    private String nationalIdPepper;

    public String getNationalIdPepper() {
        return nationalIdPepper;
    }

    public void setNationalIdPepper(String nationalIdPepper) {
        this.nationalIdPepper = nationalIdPepper;
    }

    public Cors getCors() {
        return cors;
    }

    public Cloudflare getCloudflare() {
        return cloudflare;
    }

    public RateLimit getRateLimit() {
        return rateLimit;
    }

    public Turnstile getTurnstile() {
        return turnstile;
    }

    /**
     * Cloudflare Turnstile on the public auth forms.
     *
     * <p>In A0 the switch only admits the widget's origin to the SPA shell's CSP
     * ({@link SecurityConfig#shellContentSecurityPolicy(boolean)}); nothing verifies
     * a token yet. A2's {@code TurnstileFilter} reads the same switch, and with it
     * the secret key becomes a required secret. Turn it on together with a frontend
     * built with {@code VITE_TURNSTILE_SITE_KEY}, never one without the other.
     */
    public static class Turnstile {

        /** Off by default: the widget's origin is not admitted unless Turnstile is in use. */
        private boolean enabled = false;

        /** {@code TURNSTILE_SECRET_KEY}: required when enabled (Cloudflare's test secrets rejected). */
        private String secretKey;

        /** Hostnames a passing token may come from; empty means any. */
        private List<String> allowedHostnames = new ArrayList<>();

        private String verifyUrl = "https://challenges.cloudflare.com/turnstile/v0/siteverify";

        private Duration timeout = Duration.ofSeconds(5);

        public String getSecretKey() {
            return secretKey;
        }

        public void setSecretKey(String secretKey) {
            this.secretKey = secretKey;
        }

        public List<String> getAllowedHostnames() {
            return allowedHostnames;
        }

        public void setAllowedHostnames(List<String> allowedHostnames) {
            this.allowedHostnames = allowedHostnames == null ? new ArrayList<>()
                    : allowedHostnames.stream()
                            .filter(host -> host != null && !host.isBlank())
                            .map(String::trim)
                            .toList();
        }

        public String getVerifyUrl() {
            return verifyUrl;
        }

        public void setVerifyUrl(String verifyUrl) {
            this.verifyUrl = verifyUrl;
        }

        public Duration getTimeout() {
            return timeout;
        }

        public void setTimeout(Duration timeout) {
            this.timeout = timeout;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
    }

    /**
     * Rate-limiter settings. Per-bucket capacities arrive with the A2 bucket table.
     */
    public static class RateLimit {

        /**
         * HMAC key for rate-limit bucket keys ({@code RATE_LIMIT_KEY_SECRET}, at least
         * 32 characters, checked at startup). No usable default exists.
         */
        private String keySecret;

        /** Off only in the test profile, where every IT shares one client address (A2). */
        private boolean enabled = true;

        /** Staff login, per client address (AUTH-R1). */
        private Bucket loginIp = new Bucket(60, Duration.ofMinutes(1));

        /** Staff login, per account (facility + email, HMAC-keyed) (AUTH-R1). */
        private Bucket loginAccount = new Bucket(5, Duration.ofMinutes(1));

        /** Invite acceptance, per client address. */
        private Bucket acceptInviteIp = new Bucket(10, Duration.ofMinutes(10));

        /** Asking for a reset link, per client address (SER-8). */
        private Bucket forgotPasswordIp = new Bucket(10, Duration.ofMinutes(10));

        /** Asking for a reset link, per clinic and email, whether or not anyone has it (SER-8). */
        private Bucket forgotPasswordAccount = new Bucket(3, Duration.ofHours(1));

        /** Using a reset link, per client address. */
        private Bucket resetPasswordIp = new Bucket(10, Duration.ofMinutes(10));

        /** Refresh, per client address. Fails open. */
        private Bucket refreshIp = new Bucket(60, Duration.ofMinutes(1));

        /** Public facility search, per client address. */
        private Bucket facilitySearchIp = new Bucket(30, Duration.ofMinutes(1));

        /**
         * National-ID card checks at a clinic desk, per staff role (D17). Fails closed.
         * Not affected by {@code enabled}: it is keyed per staff member, not per address.
         */
        private Bucket identityCheckStaff = new Bucket(30, Duration.ofHours(1));

        /**
         * Patient lookups by national ID, per staff member (A4). Fails closed: the
         * lookup is the one route that answers "is this number a patient here".
         */
        private Bucket patientLookupStaff = new Bucket(10, Duration.ofMinutes(1));

        /** Tries at one's own current password, per login (STP-8). Fails closed. */
        private Bucket staffPasswordChange = new Bucket(5, Duration.ofMinutes(10));

        /** Codes sent to confirm one's own email, per login (SER-2). Fails closed. */
        private Bucket staffEmailCode = new Bucket(3, Duration.ofHours(1));

        /** Licence numbers a doctor sends for checking, per login (LIC-15). Fails closed. */
        private Bucket staffLicence = new Bucket(5, Duration.ofHours(1));

        /**
         * A patient's reads of their own visits, list and single visit together, per portal account
         * (A7). Each read adds access-log rows that can't be deleted. Fails open: it is the patient's
         * own history.
         */
        private Bucket portalVisitsAccount = new Bucket(30, Duration.ofMinutes(1));

        /**
         * A patient's PDF downloads, per portal account (A8). Printing is the slowest thing a patient
         * can ask for. Fails open: only two are printed at a time anyway.
         */
        private Bucket portalPdfAccount = new Bucket(5, Duration.ofMinutes(10));

        /** A doctor's requests for patients' records from other clinics (SHR-13). Fails closed. */
        private Bucket recordShareRequestUser = new Bucket(20, Duration.ofHours(1));

        /** A patient's phone opening such a request, agreeing to it or refusing it (SHR-13). Fails closed. */
        private Bucket recordShareAnswerAccount = new Bucket(20, Duration.ofMinutes(10));

        /**
         * A doctor's reads of what was shared with them (SHR-13), each of which is a line in a log that nobody can
         * delete. Fails open: the database still decides who may read.
         */
        private Bucket recordShareReadUser = new Bucket(30, Duration.ofMinutes(10));

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public Bucket getLoginIp() {
            return loginIp;
        }

        public Bucket getLoginAccount() {
            return loginAccount;
        }

        public Bucket getAcceptInviteIp() {
            return acceptInviteIp;
        }

        public Bucket getForgotPasswordIp() {
            return forgotPasswordIp;
        }

        public Bucket getForgotPasswordAccount() {
            return forgotPasswordAccount;
        }

        public Bucket getResetPasswordIp() {
            return resetPasswordIp;
        }

        public Bucket getRefreshIp() {
            return refreshIp;
        }

        public Bucket getFacilitySearchIp() {
            return facilitySearchIp;
        }

        public Bucket getIdentityCheckStaff() {
            return identityCheckStaff;
        }

        public Bucket getPatientLookupStaff() {
            return patientLookupStaff;
        }

        public Bucket getStaffPasswordChange() {
            return staffPasswordChange;
        }

        public Bucket getStaffEmailCode() {
            return staffEmailCode;
        }

        public Bucket getStaffLicence() {
            return staffLicence;
        }

        public Bucket getPortalVisitsAccount() {
            return portalVisitsAccount;
        }

        public Bucket getPortalPdfAccount() {
            return portalPdfAccount;
        }

        public Bucket getRecordShareRequestUser() {
            return recordShareRequestUser;
        }

        public Bucket getRecordShareAnswerAccount() {
            return recordShareAnswerAccount;
        }

        public Bucket getRecordShareReadUser() {
            return recordShareReadUser;
        }

        /** One bucket's allowance: {@code capacity} requests per {@code window}. */
        public static class Bucket {

            private int capacity;

            private Duration window;

            public Bucket() {
            }

            public Bucket(int capacity, Duration window) {
                this.capacity = capacity;
                this.window = window;
            }

            public int getCapacity() {
                return capacity;
            }

            public void setCapacity(int capacity) {
                this.capacity = capacity;
            }

            public Duration getWindow() {
                return window;
            }

            public void setWindow(Duration window) {
                this.window = window;
            }
        }

        /**
         * Redis command timeout for the limiter's dedicated connection. Short, so a
         * down Redis fails a request fast (per the bucket's fail mode) instead of
         * hanging it.
         */
        private Duration commandTimeout = Duration.ofMillis(500);

        /**
         * Upper bound on one bucket operation end to end (retries included), so a slow
         * Redis cannot hold a request longer than this.
         */
        private Duration requestTimeout = Duration.ofSeconds(1);

        /**
         * After a failed connect to Redis, how long to go without retrying: callers apply
         * the bucket's fail mode immediately instead of queueing behind connect attempts.
         */
        private Duration connectBackoff = Duration.ofSeconds(2);

        public Duration getConnectBackoff() {
            return connectBackoff;
        }

        public void setConnectBackoff(Duration connectBackoff) {
            this.connectBackoff = connectBackoff;
        }

        public Duration getRequestTimeout() {
            return requestTimeout;
        }

        public void setRequestTimeout(Duration requestTimeout) {
            this.requestTimeout = requestTimeout;
        }

        public String getKeySecret() {
            return keySecret;
        }

        public void setKeySecret(String keySecret) {
            this.keySecret = keySecret;
        }

        public Duration getCommandTimeout() {
            return commandTimeout;
        }

        public void setCommandTimeout(Duration commandTimeout) {
            this.commandTimeout = commandTimeout;
        }
    }

    /**
     * Running behind Cloudflare: key per-IP rate limits on {@code CF-Connecting-IP},
     * believed only on connections from {@link #getIpRanges() Cloudflare's ranges}.
     * See {@link ClientAddressResolver}.
     */
    public static class Cloudflare {

        /** Off by default: the header means nothing unless Cloudflare is really in front. */
        private boolean enabled = false;

        /**
         * Cloudflare's published edge ranges (https://www.cloudflare.com/ips/).
         * Cloudflare changes them rarely; override with {@code CLOUDFLARE_IP_RANGES}
         * when it does.
         */
        private List<String> ipRanges = List.of(
                "173.245.48.0/20", "103.21.244.0/22", "103.22.200.0/22", "103.31.4.0/22",
                "141.101.64.0/18", "108.162.192.0/18", "190.93.240.0/20", "188.114.96.0/20",
                "197.234.240.0/22", "198.41.128.0/17", "162.158.0.0/15", "104.16.0.0/13",
                "104.24.0.0/14", "172.64.0.0/13", "131.0.72.0/22",
                "2400:cb00::/32", "2606:4700::/32", "2803:f800::/32", "2405:b500::/32",
                "2405:8100::/32", "2a06:98c0::/29", "2c0f:f248::/32");

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public List<String> getIpRanges() {
            return ipRanges;
        }

        /** An unset or blank override keeps the built-in list rather than emptying it. */
        public void setIpRanges(List<String> ipRanges) {
            if (ipRanges == null || ipRanges.stream().allMatch(range -> range == null || range.isBlank())) {
                return;
            }
            this.ipRanges = ipRanges;
        }
    }

    /**
     * Cross-origin policy. Origins are listed exactly; a wildcard is never
     * accepted (the API allows credentials, so {@code *} would be unsafe and is in
     * any case forbidden alongside credentials).
     */
    public static class Cors {

        /** Exact allowed origins, e.g. {@code https://app.carepath.example}. Empty = none. */
        private List<String> allowedOrigins = new ArrayList<>();

        public List<String> getAllowedOrigins() {
            return allowedOrigins;
        }

        public void setAllowedOrigins(List<String> allowedOrigins) {
            this.allowedOrigins = allowedOrigins;
        }
    }
}
