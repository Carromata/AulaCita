package pe.edu.aulacita.appointments;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import pe.edu.aulacita.appointments.AppointmentDtos.*;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/citas")
@PreAuthorize("isAuthenticated()")
public class CitaRestController {
    private final AppointmentService appointments;

    public CitaRestController(AppointmentService appointments) {
        this.appointments = appointments;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA','DOCENTE','APODERADO')")
    public AppointmentApiController.ApiResponse<AppointmentPage> list(
            @AuthenticationPrincipal UserDetails user,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fecha,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fechaDesde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fechaHasta,
            @RequestParam(required = false) String estado,
            @RequestParam(required = false) String modalidad,
            @RequestParam(required = false) Integer docenteId,
            @RequestParam(required = false) String busqueda) {
        if (page < 0 || page > 100_000 || size < 1 || size > 100
                || (long) page * size > Integer.MAX_VALUE) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "Los valores de paginación no son válidos.");
        }
        if (docenteId != null && docenteId < 1) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "El docente indicado no es válido.");
        }
        if (busqueda != null && busqueda.trim().length() > 160) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "La búsqueda no puede superar 160 caracteres.");
        }
        if (modalidad != null && !modalidad.isBlank()
                && !java.util.Set.of("PRESENCIAL", "VIRTUAL").contains(modalidad.trim().toUpperCase())) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "La modalidad indicada no es válida.");
        }
        LocalDate from = fecha != null ? fecha : fechaDesde;
        LocalDate to = fecha != null ? fecha : fechaHasta;
        if (from != null && to != null && from.isAfter(to)) {
            throw new AppointmentException(HttpStatus.BAD_REQUEST, "El rango de fechas no es válido.");
        }
        return AppointmentApiController.ApiResponse.of(appointments.appointmentPage(
                user.getUsername(), role(user), page, size, from, to, estado, modalidad, docenteId, busqueda));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA','DOCENTE','APODERADO')")
    public AppointmentApiController.ApiResponse<AppointmentDetail> detail(
            @AuthenticationPrincipal UserDetails user, @PathVariable int id) {
        return AppointmentApiController.ApiResponse.of(
                appointments.appointmentDetail(user.getUsername(), role(user), id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA','DOCENTE','APODERADO')")
    public AppointmentApiController.ApiResponse<AppointmentView> create(
            @AuthenticationPrincipal UserDetails user, @Valid @RequestBody BookingRequest request) {
        return AppointmentApiController.ApiResponse.of(
                appointments.reserve(user.getUsername(), role(user), request));
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA','DOCENTE','APODERADO')")
    public AppointmentApiController.ApiResponse<AppointmentView> update(
            @AuthenticationPrincipal UserDetails user, @PathVariable int id,
            @Valid @RequestBody AppointmentUpdateRequest request) {
        return AppointmentApiController.ApiResponse.of(
                appointments.updateAppointment(user.getUsername(), role(user), id, request));
    }

    @PostMapping("/{id}/cancelaciones")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA','DOCENTE','APODERADO')")
    public AppointmentApiController.ApiResponse<AppointmentView> cancel(
            @AuthenticationPrincipal UserDetails user, @PathVariable int id,
            @Valid @RequestBody CancellationRequest request) {
        return AppointmentApiController.ApiResponse.of(
                appointments.cancel(user.getUsername(), role(user), id, request));
    }

    private String role(UserDetails user) {
        return user.getAuthorities().stream()
                .map(authority -> authority.getAuthority().replaceFirst("^ROLE_", ""))
                .findFirst()
                .orElseThrow(() -> new AppointmentException(HttpStatus.FORBIDDEN,
                        "La cuenta no tiene un rol válido."));
    }
}
