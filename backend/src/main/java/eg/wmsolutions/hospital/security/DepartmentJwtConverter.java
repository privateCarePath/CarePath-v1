package eg.wmsolutions.hospital.security;

import java.util.List;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/** One session = one active department; it becomes the only authority (DEPT_NURSE, DEPT_ADMIN...). */
@Component
public class DepartmentJwtConverter implements Converter<Jwt, AbstractAuthenticationToken> {
    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        String dept = jwt.getClaimAsString(CurrentUser.CLAIM_DEPT);
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("DEPT_" + dept)), jwt.getSubject());
    }
}
