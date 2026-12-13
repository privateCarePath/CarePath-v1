package eg.wmsolutions.hospital.identity;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class HospitalService {
    private final HospitalRepository hospitals;
    private final PermissionRepository permissions;
    private final ApplicationEventPublisher events;

    public HospitalService(HospitalRepository hospitals, PermissionRepository permissions, ApplicationEventPublisher events) {
        this.hospitals = hospitals;
        this.permissions = permissions;
        this.events = events;
    }

    @Transactional
    public Hospital create(String name) {
        // Flush first: the permission copy below is plain SQL and needs the hospital row to exist for its foreign key.
        Hospital h = hospitals.saveAndFlush(new Hospital(name));
        permissions.copyDefaults(h.getId());
        events.publishEvent(new HospitalCreatedEvent(h.getId()));
        return h;
    }
}
