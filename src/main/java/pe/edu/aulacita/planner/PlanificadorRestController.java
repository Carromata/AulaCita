package pe.edu.aulacita.planner;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import pe.edu.aulacita.appointments.AppointmentApiController;
import pe.edu.aulacita.appointments.AppointmentException;

import java.time.LocalDate;

import static pe.edu.aulacita.planner.PlanificadorDtos.*;

@RestController
@RequestMapping("/api/planificador")
@PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA','DOCENTE')")
public class PlanificadorRestController {
    private final PlanificadorService planner;

    public PlanificadorRestController(PlanificadorService planner) {
        this.planner = planner;
    }

    @GetMapping
    public AppointmentApiController.ApiResponse<PlanificadorData> get(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam(defaultValue = "TODOS") String area,
            @RequestParam(required = false) Integer docenteId,
            @AuthenticationPrincipal UserDetails user) {
        return AppointmentApiController.ApiResponse.of(
                planner.get(desde == null ? LocalDate.now(java.time.ZoneId.of("America/Lima")) : desde,
                        area, docenteId, user.getUsername(), role(user)));
    }

    @GetMapping("/huecos")
    public AppointmentApiController.ApiResponse<PlanificadorHuecos> freeSlots(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fecha,
            @RequestParam @Min(15) @Max(240) int duracionMinutos,
            @RequestParam(defaultValue = "TODOS") String area,
            @RequestParam(required = false) Integer docenteId,
            @AuthenticationPrincipal UserDetails user) {
        return AppointmentApiController.ApiResponse.of(planner.freeSlots(
                fecha, duracionMinutos, area, docenteId, user.getUsername(), role(user)));
    }

    @PostMapping("/simulaciones")
    public AppointmentApiController.ApiResponse<ReschedulePlan> simulate(
            @AuthenticationPrincipal UserDetails user, @Valid @RequestBody SimulationRequest request) {
        return AppointmentApiController.ApiResponse.of(planner.simulate(user.getUsername(), role(user), request));
    }

    @PostMapping("/reprogramaciones")
    public AppointmentApiController.ApiResponse<java.util.List<AppointmentBlock>> commit(
            @AuthenticationPrincipal UserDetails user, @Valid @RequestBody CommitRequest request) {
        return AppointmentApiController.ApiResponse.of(planner.commit(user.getUsername(), role(user), request));
    }

    private String role(UserDetails user) {
        return user.getAuthorities().stream()
                .map(authority -> authority.getAuthority().replaceFirst("^ROLE_", ""))
                .findFirst().orElseThrow(() -> new AppointmentException(
                        org.springframework.http.HttpStatus.FORBIDDEN, "La cuenta no tiene un rol válido."));
    }
}
