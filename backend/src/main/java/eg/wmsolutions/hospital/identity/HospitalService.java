package eg.wmsolutions.hospital.identity;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class HospitalService {
    private final HospitalRepository hospitals;
    private final PermissionRepository permissions;

    public HospitalService(HospitalRepository hospitals, PermissionRepository permissions) {
        this.hospitals = hospitals;
        this.permissions = permissions;
    }

    @Transactional
    public Hospital create(String name) {
        // Flush first: the permission copy below is plain SQL and needs the hospital row to exist for its foreign key.
        Hospital h = hospitals.saveAndFlush(new Hospital(name));
        permissions.copyDefaults(h.getId());
        return h;
    }
}
