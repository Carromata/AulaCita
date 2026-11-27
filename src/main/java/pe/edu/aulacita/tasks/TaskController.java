package pe.edu.aulacita.tasks;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import pe.edu.aulacita.appointments.AppointmentApiController;
import pe.edu.aulacita.appointments.AppointmentException;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static pe.edu.aulacita.tasks.TaskDtos.*;

@RestController
@RequestMapping("/api/v1/tareas")
@PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA','DOCENTE')")
public class TaskController {
    private static final Set<String> ALLOWED = Set.of(
            "ADMINISTRADOR", "SUPERADMINISTRADOR", "SECRETARIA", "DOCENTE");
    private final TaskService tasks;

    public TaskController(TaskService tasks) {
        this.tasks = tasks;
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public AppointmentApiController.ApiResponse<List<TaskView>> list(@AuthenticationPrincipal UserDetails user) {
        return AppointmentApiController.ApiResponse.of(tasks.list(user.getUsername(), role(user)));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("isAuthenticated()")
    public AppointmentApiController.ApiResponse<TaskView> create(
            @AuthenticationPrincipal UserDetails user, @Valid @RequestBody TaskUpsertRequest request) {
        return AppointmentApiController.ApiResponse.of(tasks.create(user.getUsername(), role(user), request));
    }

    @PutMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public AppointmentApiController.ApiResponse<TaskView> update(
            @AuthenticationPrincipal UserDetails user, @PathVariable int id,
            @Valid @RequestBody TaskUpsertRequest request) {
        return AppointmentApiController.ApiResponse.of(tasks.update(user.getUsername(), role(user), id, request));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("isAuthenticated()")
    public AppointmentApiController.ApiResponse<Void> delete(
            @AuthenticationPrincipal UserDetails user, @PathVariable int id) {
        tasks.delete(user.getUsername(), role(user), id);
        return AppointmentApiController.ApiResponse.of(null);
    }

    private String role(UserDetails user) {
        String role = user.getAuthorities().stream()
                .map(a -> a.getAuthority().replaceFirst("^ROLE_", ""))
                .filter(v -> !v.isBlank()).findFirst().orElse("");
        if (!ALLOWED.contains(role)) {
            throw new AppointmentException(HttpStatus.FORBIDDEN, "La cuenta no tiene un rol válido.");
        }
        return role;
    }
}
