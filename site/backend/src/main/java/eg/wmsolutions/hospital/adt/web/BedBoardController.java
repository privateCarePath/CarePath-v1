package eg.wmsolutions.hospital.adt.web;

import eg.wmsolutions.hospital.adt.BedBoardService;
import eg.wmsolutions.hospital.adt.BedStatus;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class BedBoardController {
    public record StatusRequest(@NotNull BedStatus status) {
    }

    private final BedBoardService service;

    public BedBoardController(BedBoardService service) {
        this.service = service;
    }

    @GetMapping("/wards")
    @PreAuthorize("@perm.can(authentication, 'BEDS', 'VIEW') or @perm.can(authentication, 'NURSING', 'VIEW') or @perm.can(authentication, 'NUTRITION', 'VIEW')")
    public List<BedBoardService.WardView> wards() {
        return service.board();
    }

    @PatchMapping("/beds/{id}/status")
    @PreAuthorize("@perm.can(authentication, 'BEDS', 'EDIT')")
    public BedBoardService.BedView setStatus(@PathVariable UUID id, @Valid @RequestBody StatusRequest body, HttpServletRequest req) {
        return service.setStatus(id, body.status(), req.getRemoteAddr());
    }
}
