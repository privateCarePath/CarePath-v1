package eg.wmsolutions.hospital.identity;

import eg.wmsolutions.hospital.security.CurrentUser;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Display names for "ordered by", "approved by"... within the caller's hospital only. */
@Service
public class UserDirectory {
    private final AppUserRepository users;

    public UserDirectory(AppUserRepository users) {
        this.users = users;
    }

    @Transactional(readOnly = true)
    public Map<UUID, String> names(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return users.findByHospitalIdAndIdIn(CurrentUser.require().hospitalId(), ids).stream()
                .collect(Collectors.toMap(AppUser::getId, AppUser::getFullName));
    }
}
