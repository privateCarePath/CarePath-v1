package eg.wmsolutions.hospital.nursing.web;

import eg.wmsolutions.hospital.nursing.DietType;
import eg.wmsolutions.hospital.nursing.DoseStatus;
import eg.wmsolutions.hospital.nursing.FluidDirection;
import eg.wmsolutions.hospital.nursing.FluidKind;
import eg.wmsolutions.hospital.nursing.MarService;
import eg.wmsolutions.hospital.nursing.Meal;
import eg.wmsolutions.hospital.nursing.MealStatus;
import eg.wmsolutions.hospital.nursing.NursingChartService;
import eg.wmsolutions.hospital.nursing.NutritionService;
import eg.wmsolutions.hospital.nursing.Shift;
import eg.wmsolutions.hospital.nursing.ShiftWindow;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Nursing shift (NURSING), bedside charting (NURSING_ENTRY) and nutrition (NUTRITION). */
@RestController
@RequestMapping("/api/v1")
public class NursingController {
    public record RecordDose(Instant scheduledAt, @NotNull DoseStatus status, @Size(max = 300) String reason) {
    }

    public record Reason(@NotBlank @Size(min = 3, max = 300) String reason) {
    }

    /** Plausible human ranges: anything outside is a typing mistake, not a reading. */
    public record Vitals(Instant measuredAt,
                         @DecimalMin("30.0") @DecimalMax("45.0") BigDecimal temperature,
                         @Min(20) @Max(250) Integer pulse,
                         @Min(4) @Max(80) Integer respRate,
                         @Min(40) @Max(300) Integer bpSystolic,
                         @Min(20) @Max(200) Integer bpDiastolic,
                         @Min(50) @Max(100) Integer spo2,
                         @Min(0) @Max(10) Integer pain,
                         @Min(20) @Max(800) Integer bloodSugar,
                         @Size(max = 500) String note) {
    }

    public record Fluid(@NotNull FluidDirection direction, @NotNull FluidKind kind, @Min(1) @Max(5000) int amountMl, Instant measuredAt,
                        @Size(max = 300) String note) {
    }

    public record Note(@NotBlank @Size(max = 4000) String note) {
    }

    public record Diet(@NotNull DietType dietType, @Size(max = 300) String note) {
    }

    public record MealEntry(@NotNull LocalDate date, @NotNull Meal meal, @NotNull MealStatus status, @Size(max = 300) String note) {
    }

    private final MarService mar;
    private final NursingChartService chart;
    private final NutritionService nutrition;

    public NursingController(MarService mar, NursingChartService chart, NutritionService nutrition) {
        this.mar = mar;
        this.chart = chart;
        this.nutrition = nutrition;
    }

    // ---- medication rounds ----
    /** Without date and shift: the shift running now. */
    @GetMapping("/wards/{wardId}/mar")
    @PreAuthorize("@perm.can(authentication, 'NURSING', 'VIEW')")
    public MarService.Mar mar(@PathVariable UUID wardId,
                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                              @RequestParam(required = false) Shift shift) {
        ShiftWindow w = date == null || shift == null ? ShiftWindow.current(Instant.now()) : ShiftWindow.of(date, shift);
        return mar.forWard(wardId, w);
    }

    @PostMapping("/prescriptions/{id}/doses")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'NURSING', 'EDIT')")
    public MarService.DoseView recordDose(@PathVariable UUID id, @Valid @RequestBody RecordDose body, HttpServletRequest req) {
        return mar.record(id, body.scheduledAt(), body.status(), body.reason(), req.getRemoteAddr());
    }

    @PostMapping("/doses/{id}/void")
    @PreAuthorize("@perm.can(authentication, 'NURSING', 'EDIT')")
    public ResponseEntity<Void> voidDose(@PathVariable UUID id, @Valid @RequestBody Reason body, HttpServletRequest req) {
        mar.voidRecord(id, body.reason(), req.getRemoteAddr());
        return ResponseEntity.noContent().build();
    }

    // ---- bedside charting ----
    @GetMapping("/admissions/{id}/vitals")
    @PreAuthorize("@perm.can(authentication, 'NURSING_ENTRY', 'VIEW') or @perm.can(authentication, 'NURSING', 'VIEW')")
    public List<NursingChartService.VitalsView> vitals(@PathVariable UUID id) {
        return chart.vitals(id);
    }

    @PostMapping("/admissions/{id}/vitals")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'NURSING_ENTRY', 'EDIT')")
    public NursingChartService.VitalsView addVitals(@PathVariable UUID id, @Valid @RequestBody Vitals b, HttpServletRequest req) {
        return chart.addVitals(id, new NursingChartService.NewVitals(b.measuredAt(), b.temperature(), b.pulse(), b.respRate(), b.bpSystolic(),
                b.bpDiastolic(), b.spo2(), b.pain(), b.bloodSugar(), b.note()), req.getRemoteAddr());
    }

    @GetMapping("/admissions/{id}/fluids")
    @PreAuthorize("@perm.can(authentication, 'NURSING_ENTRY', 'VIEW') or @perm.can(authentication, 'NURSING', 'VIEW')")
    public NursingChartService.FluidDay fluids(@PathVariable UUID id,
                                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return chart.fluidDay(id, date);
    }

    @PostMapping("/admissions/{id}/fluids")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'NURSING_ENTRY', 'EDIT')")
    public NursingChartService.FluidView addFluid(@PathVariable UUID id, @Valid @RequestBody Fluid b, HttpServletRequest req) {
        return chart.addFluid(id, b.direction(), b.kind(), b.amountMl(), b.measuredAt(), b.note(), req.getRemoteAddr());
    }

    @GetMapping("/admissions/{id}/nursing-notes")
    @PreAuthorize("@perm.can(authentication, 'NURSING_ENTRY', 'VIEW') or @perm.can(authentication, 'NURSING', 'VIEW')")
    public List<NursingChartService.NoteView> notes(@PathVariable UUID id) {
        return chart.notes(id);
    }

    @PostMapping("/admissions/{id}/nursing-notes")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'NURSING_ENTRY', 'EDIT')")
    public NursingChartService.NoteView addNote(@PathVariable UUID id, @Valid @RequestBody Note b, HttpServletRequest req) {
        return chart.addNote(id, b.note(), req.getRemoteAddr());
    }

    // ---- nutrition ----
    @GetMapping("/wards/{wardId}/meals")
    @PreAuthorize("@perm.can(authentication, 'NUTRITION', 'VIEW')")
    public NutritionService.WardMeals meals(@PathVariable UUID wardId,
                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return nutrition.forWard(wardId, date);
    }

    @GetMapping("/admissions/{id}/diet")
    @PreAuthorize("@perm.can(authentication, 'NUTRITION', 'VIEW')")
    public List<NutritionService.DietView> diet(@PathVariable UUID id) {
        return nutrition.dietHistory(id);
    }

    @PostMapping("/admissions/{id}/diet")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'NUTRITION', 'EDIT')")
    public NutritionService.DietView orderDiet(@PathVariable UUID id, @Valid @RequestBody Diet b, HttpServletRequest req) {
        return nutrition.orderDiet(id, b.dietType(), b.note(), req.getRemoteAddr());
    }

    @PostMapping("/admissions/{id}/meals")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("@perm.can(authentication, 'NUTRITION', 'EDIT')")
    public NutritionService.MealView recordMeal(@PathVariable UUID id, @Valid @RequestBody MealEntry b, HttpServletRequest req) {
        return nutrition.recordMeal(id, b.date(), b.meal(), b.status(), b.note(), req.getRemoteAddr());
    }
}
