package pe.edu.aulacita.appointments;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import pe.edu.aulacita.appointments.GestionOperativaDtos.*;

import java.util.List;

@RestController
@RequestMapping("/api/gestion")
@PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA')")
public class GestionOperativaRestController {
    private final GestionOperativaService management;

    public GestionOperativaRestController(GestionOperativaService management) {
        this.management = management;
    }

    @GetMapping
    public AppointmentApiController.ApiResponse<GestionOperativaData> all() {
        return AppointmentApiController.ApiResponse.of(
                new GestionOperativaData(management.spaces(), management.schedules(), management.rules()));
    }

    @GetMapping("/espacios")
    public AppointmentApiController.ApiResponse<List<Espacio>> spaces() {
        return AppointmentApiController.ApiResponse.of(management.spaces());
    }

    @PostMapping("/espacios")
    @ResponseStatus(HttpStatus.CREATED)
    public AppointmentApiController.ApiResponse<Espacio> createSpace(@Valid @RequestBody EspacioCreate input) {
        return AppointmentApiController.ApiResponse.of(management.createSpace(input));
    }

    @PatchMapping("/espacios/{id}")
    public AppointmentApiController.ApiResponse<Espacio> updateSpace(
            @PathVariable int id, @Valid @RequestBody EspacioInput input) {
        return AppointmentApiController.ApiResponse.of(management.updateSpace(id, input));
    }

    @DeleteMapping("/espacios/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteSpace(@PathVariable int id, @RequestHeader("If-Match") String version) {
        management.deactivateSpace(id, version);
    }

    @GetMapping("/horarios")
    public AppointmentApiController.ApiResponse<List<Jornada>> schedules() {
        return AppointmentApiController.ApiResponse.of(management.schedules());
    }

    @PostMapping("/horarios")
    @ResponseStatus(HttpStatus.CREATED)
    public AppointmentApiController.ApiResponse<Jornada> createSchedule(@Valid @RequestBody JornadaCreate input) {
        return AppointmentApiController.ApiResponse.of(management.createSchedule(input));
    }

    @PatchMapping("/horarios/{id}")
    public AppointmentApiController.ApiResponse<Jornada> updateSchedule(
            @PathVariable int id, @Valid @RequestBody JornadaInput input) {
        return AppointmentApiController.ApiResponse.of(management.updateSchedule(id, input));
    }

    @DeleteMapping("/horarios/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteSchedule(@PathVariable int id, @RequestHeader("If-Match") String version) {
        management.deactivateSchedule(id, version);
    }

    @GetMapping("/reglas")
    public AppointmentApiController.ApiResponse<Regla> rules() {
        return AppointmentApiController.ApiResponse.of(management.rules());
    }

    @PutMapping("/reglas")
    public AppointmentApiController.ApiResponse<Regla> updateRules(@Valid @RequestBody ReglaInput input) {
        return AppointmentApiController.ApiResponse.of(management.updateRules(input));
    }

    public record GestionOperativaData(List<Espacio> espacios, List<Jornada> horarios, Regla reglas) {
    }
}
