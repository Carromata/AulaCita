package pe.edu.aulacita.followup;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import pe.edu.aulacita.appointments.AppointmentApiController;
import pe.edu.aulacita.appointments.AppointmentException;
import pe.edu.aulacita.followup.SeguimientoDtos.*;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

@RestController
@RequestMapping("/api/seguimiento")
@PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA','DOCENTE')")
public class SeguimientoRestController {
    private static final ZoneId SCHOOL_ZONE = ZoneId.of("America/Lima");
    private final SeguimientoService followUp;

    public SeguimientoRestController(SeguimientoService followUp) {
        this.followUp = followUp;
    }

    @GetMapping
    public AppointmentApiController.ApiResponse<SeguimientoData> get(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @AuthenticationPrincipal UserDetails user) {
        LocalDate today = LocalDate.now(SCHOOL_ZONE);
        return AppointmentApiController.ApiResponse.of(followUp.get(user.getUsername(), role(user),
                desde == null ? today.minusDays(30) : desde, hasta == null ? today.plusDays(90) : hasta));
    }

    @GetMapping("/columnas/{estado}")
    public AppointmentApiController.ApiResponse<SeguimientoPage> column(
            @PathVariable String estado,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limite,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @AuthenticationPrincipal UserDetails user) {
        LocalDate today = LocalDate.now(SCHOOL_ZONE);
        int offset;
        try {
            offset = cursor == null || cursor.isBlank() ? 0 : Integer.parseInt(cursor);
            if (offset < 0) throw new NumberFormatException();
        } catch (NumberFormatException ex) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "Cursor de seguimiento no válido.");
        }
        return AppointmentApiController.ApiResponse.of(followUp.column(user.getUsername(), role(user), estado,
                desde == null ? today.minusDays(30) : desde, hasta == null ? today.plusDays(90) : hasta,
                offset, limite));
    }

    @GetMapping("/casos")
    public AppointmentApiController.ApiResponse<List<CasoDto>> cases(@AuthenticationPrincipal UserDetails user) {
        return AppointmentApiController.ApiResponse.of(followUp.cases(user.getUsername(), role(user)));
    }

    @GetMapping("/casos/estudiantes")
    public AppointmentApiController.ApiResponse<List<EstudianteOption>> students(
            @AuthenticationPrincipal UserDetails user) {
        return AppointmentApiController.ApiResponse.of(followUp.students(user.getUsername(), role(user)));
    }

    @PostMapping("/casos")
    @ResponseStatus(HttpStatus.CREATED)
    public AppointmentApiController.ApiResponse<CasoDto> createCase(
            @AuthenticationPrincipal UserDetails user, @Valid @RequestBody CasoInput request) {
        return AppointmentApiController.ApiResponse.of(
                followUp.createCase(user.getUsername(), role(user), request));
    }

    @GetMapping("/casos/{id}")
    public AppointmentApiController.ApiResponse<CasoDto> getCase(
            @AuthenticationPrincipal UserDetails user, @PathVariable int id) {
        return AppointmentApiController.ApiResponse.of(
                followUp.caseDetail(id, user.getUsername(), role(user)));
    }

    @PatchMapping("/casos/{id}")
    public AppointmentApiController.ApiResponse<CasoDto> updateCase(
            @AuthenticationPrincipal UserDetails user, @PathVariable int id,
            @Valid @RequestBody CasoInput request) {
        return AppointmentApiController.ApiResponse.of(
                followUp.updateCase(id, user.getUsername(), role(user), request));
    }

    @GetMapping("/casos/{id}/notas")
    public AppointmentApiController.ApiResponse<List<NotaDto>> notes(
            @AuthenticationPrincipal UserDetails user, @PathVariable int id) {
        return AppointmentApiController.ApiResponse.of(
                followUp.notes(id, user.getUsername(), role(user)));
    }

    @PostMapping("/casos/{id}/notas")
    @ResponseStatus(HttpStatus.CREATED)
    public AppointmentApiController.ApiResponse<NotaDto> addNote(
            @AuthenticationPrincipal UserDetails user, @PathVariable int id,
            @Valid @RequestBody NotaInput request) {
        return AppointmentApiController.ApiResponse.of(
                followUp.addNote(id, user.getUsername(), role(user), request));
    }

    @PostMapping("/casos/{id}/cierre")
    public AppointmentApiController.ApiResponse<CierreDto> closeCase(
            @AuthenticationPrincipal UserDetails user, @PathVariable int id,
            @Valid @RequestBody CierreInput request) {
        return AppointmentApiController.ApiResponse.of(
                followUp.closeCase(id, user.getUsername(), role(user), request));
    }

    private String role(UserDetails user) {
        return user.getAuthorities().stream()
                .map(authority -> authority.getAuthority().replaceFirst("^ROLE_", ""))
                .findFirst().orElseThrow(() -> new AppointmentException(HttpStatus.FORBIDDEN,
                        "La cuenta no tiene un rol válido."));
    }
}
