package eg.wmsolutions.hospital.discharge.web;

import eg.wmsolutions.hospital.discharge.DischargeService;
import eg.wmsolutions.hospital.discharge.DischargeType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** DISCHARGE screen. Writing the order also needs ROUND.EDIT, so only doctors can do it. */
@RestController
@RequestMapping("/api/v1")
public class DischargeController {
    public record WriteOrder(@NotNull DischargeType type, @NotBlank @Size(max = 4000) String summary, @Size(max = 1000) String followUp) {
    }

    private final DischargeService discharge;

    public DischargeController(DischargeService discharge) {
        this.discharge = discharge;
    }

    @GetMapping("/discharges")
    @PreAuthorize("@perm.can(authentication, 'DISCHARGE', 'VIEW')")
    public List<DischargeService.Row> inpatients() {
        return discharge.inpatients();
    }

    @GetMapping("/admissions/{id}/discharge-checklist")
    @PreAuthorize("@perm.can(authentication, 'DISCHARGE', 'VIEW')")
    public DischargeService.Checklist checklist(@PathVariable UUID id) {
        return discharge.checklist(id);
    }

    @PostMapping("/admissions/{id}/discharge-order")
    @PreAuthorize("@perm.can(authentication, 'DISCHARGE', 'EDIT') and @perm.can(authentication, 'ROUND', 'EDIT')")
    public DischargeService.OrderView writeOrder(@PathVariable UUID id, @Valid @RequestBody WriteOrder b, HttpServletRequest req) {
        return discharge.writeOrder(id, b.type(), b.summary(), b.followUp(), req.getRemoteAddr());
    }

    @PostMapping("/admissions/{id}/discharge")
    @PreAuthorize("@perm.can(authentication, 'DISCHARGE', 'APPROVE')")
    public DischargeService.Checklist discharge(@PathVariable UUID id, HttpServletRequest req) {
        return discharge.discharge(id, req.getRemoteAddr());
    }
}
