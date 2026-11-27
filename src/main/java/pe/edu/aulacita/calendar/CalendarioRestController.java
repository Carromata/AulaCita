package pe.edu.aulacita.calendar;

import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import pe.edu.aulacita.appointments.AppointmentApiController;
import pe.edu.aulacita.appointments.AppointmentException;
import pe.edu.aulacita.calendar.CalendarioDtos.*;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/calendario")
@PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA','DOCENTE','APODERADO')")
public class CalendarioRestController {
    private final CalendarioService calendar;

    public CalendarioRestController(CalendarioService calendar) {
        this.calendar = calendar;
    }

    @GetMapping
    public AppointmentApiController.ApiResponse<CalendarioData> get(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) String modalidad,
            @RequestParam(required = false) String estado,
            @RequestParam(required = false) Integer docenteId,
            @AuthenticationPrincipal UserDetails user) {
        return AppointmentApiController.ApiResponse.of(calendar.get(
                desde, hasta, modalidad, estado, docenteId, user.getUsername(), role(user)));
    }

    @GetMapping("/docentes")
    public AppointmentApiController.ApiResponse<java.util.List<DocenteOption>> teachers(
            @AuthenticationPrincipal UserDetails user) {
        return AppointmentApiController.ApiResponse.of(calendar.teachers(user.getUsername(), role(user)));
    }

    @PostMapping("/eventos")
    @ResponseStatus(HttpStatus.CREATED)
    public AppointmentApiController.ApiResponse<EventoDto> create(
            @AuthenticationPrincipal UserDetails user, @Valid @RequestBody EventoInput request) {
        return AppointmentApiController.ApiResponse.of(calendar.create(user.getUsername(), role(user), request));
    }

    @PatchMapping("/eventos/{id}")
    public AppointmentApiController.ApiResponse<EventoDto> update(
            @AuthenticationPrincipal UserDetails user, @PathVariable int id,
            @Valid @RequestBody EventoInput request) {
        return AppointmentApiController.ApiResponse.of(calendar.update(user.getUsername(), role(user), id, request));
    }

    @DeleteMapping("/eventos/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal UserDetails user, @PathVariable int id,
                       @RequestHeader("If-Match") String version) {
        calendar.delete(user.getUsername(), role(user), id, version);
    }

    private String role(UserDetails user) {
        return user.getAuthorities().stream()
                .map(authority -> authority.getAuthority().replaceFirst("^ROLE_", ""))
                .findFirst().orElseThrow(() -> new AppointmentException(HttpStatus.FORBIDDEN,
                        "La cuenta no tiene un rol válido."));
    }
}
