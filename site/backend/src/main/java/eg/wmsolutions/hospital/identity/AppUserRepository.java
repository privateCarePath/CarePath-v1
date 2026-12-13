package eg.wmsolutions.hospital.identity;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AppUserRepository extends JpaRepository<AppUser, UUID> {
    /** Login only: runs before there is a tenant. */
    Optional<AppUser> findByUsername(String username);

    Optional<AppUser> findByIdAndHospitalId(UUID id, UUID hospitalId);

    Page<AppUser> findByHospitalId(UUID hospitalId, Pageable pageable);

    boolean existsByUsername(String username);

    java.util.List<AppUser> findByHospitalIdAndIdIn(UUID hospitalId, java.util.Collection<UUID> ids);
}
