package pe.edu.aulacita.map;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.aulacita.appointments.AppointmentApiController;

@RestController
@RequestMapping("/api/v1")
public class MapController {
    private final MapService map;

    public MapController(MapService map) {
        this.map = map;
    }

    @GetMapping("/mapa")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA')")
    public AppointmentApiController.ApiResponse<MapDtos.MapView> map() {
        return AppointmentApiController.ApiResponse.of(map.map());
    }
}
