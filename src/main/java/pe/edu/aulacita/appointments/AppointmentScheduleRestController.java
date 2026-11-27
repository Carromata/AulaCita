package pe.edu.aulacita.appointments;

import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static pe.edu.aulacita.appointments.AppointmentDtos.HorarioRequest;

@RestController
@RequestMapping("/api/citas")
public class AppointmentScheduleRestController {
    private final AppointmentService appointments;

    public AppointmentScheduleRestController(AppointmentService appointments) {
        this.appointments = appointments;
    }

    @PatchMapping("/{id}/horario")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA','DOCENTE')")
    public ApiResponse<AppointmentDtos.AppointmentView> updateSchedule(
            @AuthenticationPrincipal UserDetails user,
            @PathVariable int id,
            @Valid @RequestBody HorarioRequest request) {
        String role = user.getAuthorities().stream()
                .map(authority -> authority.getAuthority().replaceFirst("^ROLE_", ""))
                .findFirst()
                .orElseThrow(() -> new AppointmentException(
                        org.springframework.http.HttpStatus.FORBIDDEN, "La cuenta no tiene un rol."));
        return ApiResponse.of(appointments.updateSchedule(user.getUsername(), role, id, request));
    }

    @PatchMapping("/{id}/estado")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA','DOCENTE')")
    public ApiResponse<AppointmentDtos.AppointmentView> updateStatus(
            @AuthenticationPrincipal UserDetails user,
            @PathVariable int id,
            @Valid @RequestBody AppointmentDtos.EstadoRequest request) {
        String role = user.getAuthorities().stream()
                .map(authority -> authority.getAuthority().replaceFirst("^ROLE_", ""))
                .findFirst()
                .orElseThrow(() -> new AppointmentException(
                        org.springframework.http.HttpStatus.FORBIDDEN, "La cuenta no tiene un rol."));
        return ApiResponse.of(appointments.transitionStatus(user.getUsername(), role, id, request));
    }

    public record ApiResponse<T>(T data) {
        static <T> ApiResponse<T> of(T data) {
            return new ApiResponse<>(data);
        }
    }
}
