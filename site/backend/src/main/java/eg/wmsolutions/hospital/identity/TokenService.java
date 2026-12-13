package eg.wmsolutions.hospital.identity;

import eg.wmsolutions.hospital.common.Tokens;
import eg.wmsolutions.hospital.security.CurrentUser;
import eg.wmsolutions.hospital.security.SecurityProperties;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Short-lived access JWT + rotating opaque refresh token. Reusing a rotated refresh token revokes the whole sign-in. */
@Service
public class TokenService {
    public record Issued(String accessToken, String refreshToken) {
    }

    private final JwtEncoder encoder;
    private final RefreshTokenRepository refreshTokens;
    private final AppUserRepository users;
    private final SecurityProperties props;

    public TokenService(JwtEncoder encoder, RefreshTokenRepository refreshTokens, AppUserRepository users, SecurityProperties props) {
        this.encoder = encoder;
        this.refreshTokens = refreshTokens;
        this.users = users;
        this.props = props;
    }

    @Transactional
    public Issued issue(AppUser user, Department department, UUID familyId) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("carepath-hospital")
                .subject(user.getId().toString())
                .issuedAt(now)
                .expiresAt(now.plus(props.accessTokenTtl()))
                .claim(CurrentUser.CLAIM_TENANT, user.getHospitalId().toString())
                .claim(CurrentUser.CLAIM_DEPT, department.name())
                .build();
        String access = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        String refresh = Tokens.random();
        refreshTokens.save(new RefreshToken(user.getId(), familyId, Tokens.sha256(refresh), department, now.plus(props.refreshTokenTtl())));
        return new Issued(access, refresh);
    }

    @Transactional(noRollbackFor = InvalidCredentialsException.class)
    public Issued rotate(String presentedRefresh) {
        Instant now = Instant.now();
        RefreshToken token = refreshTokens.findByTokenHash(Tokens.sha256(presentedRefresh))
                .orElseThrow(InvalidCredentialsException::new);
        if (token.getRevokedAt() != null) {
            // A rotated token came back: someone else may hold this sign-in. End it everywhere.
            refreshTokens.revokeFamily(token.getFamilyId(), now);
            throw new InvalidCredentialsException();
        }
        if (!token.isUsable(now)) {
            throw new InvalidCredentialsException();
        }
        AppUser user = users.findById(token.getUserId()).orElseThrow(InvalidCredentialsException::new);
        if (user.getStatus() != UserStatus.ACTIVE || !user.getDepartments().contains(token.getDepartment())) {
            refreshTokens.revokeFamily(token.getFamilyId(), now);
            throw new InvalidCredentialsException();
        }
        token.revoke(now);
        return issue(user, token.getDepartment(), token.getFamilyId());
    }

    @Transactional
    public void revoke(String presentedRefresh) {
        refreshTokens.findByTokenHash(Tokens.sha256(presentedRefresh))
                .ifPresent(t -> refreshTokens.revokeFamily(t.getFamilyId(), Instant.now()));
    }
}
