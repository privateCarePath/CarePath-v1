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
        Hospital h = hospitals.save(new Hospital(name));
        permissions.copyDefaults(h.getId());
        return h;
    }
}
