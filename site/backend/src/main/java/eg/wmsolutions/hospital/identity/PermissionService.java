package eg.wmsolutions.hospital.identity;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

/** Answers "may this department do this on this screen?" for one hospital. Cached per hospital, cleared on change. */
@Service
public class PermissionService {
    private final PermissionRepository repository;
    private final Map<UUID, Map<Department, Map<Screen, Set<Action>>>> cache = new ConcurrentHashMap<>();

    public PermissionService(PermissionRepository repository) {
        this.repository = repository;
    }

    public boolean can(UUID hospitalId, Department department, Screen screen, Action action) {
        return grants(hospitalId, department).getOrDefault(screen, Set.of()).contains(action);
    }

    public Map<Screen, Set<Action>> grants(UUID hospitalId, Department department) {
        return cache.computeIfAbsent(hospitalId, repository::load).getOrDefault(department, Map.of());
    }

    public void replace(UUID hospitalId, Department department, Map<Screen, Set<Action>> grants) {
        Map<Screen, Set<Action>> clean = new EnumMap<>(Screen.class);
        grants.forEach((s, a) -> {
            if (!a.isEmpty()) {
                // Any grant implies the screen can be opened.
                EnumSet<Action> set = EnumSet.copyOf(a);
                set.add(Action.VIEW);
                clean.put(s, set);
            }
        });
        if (department == Department.ADMIN && !clean.getOrDefault(Screen.USERS, Set.of()).contains(Action.EDIT)) {
            throw new IllegalArgumentException("ADMIN must keep USERS.EDIT, or nobody could fix permissions again");
        }
        repository.replace(hospitalId, department, clean);
        cache.remove(hospitalId);
    }

    public void evict(UUID hospitalId) {
        cache.remove(hospitalId);
    }
}
