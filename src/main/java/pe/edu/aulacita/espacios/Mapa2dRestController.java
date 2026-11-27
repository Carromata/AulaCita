package pe.edu.aulacita.espacios;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

@RestController
@RequestMapping("/api/mapa-2d")
public class Mapa2dRestController {
    private static final ZoneId SCHOOL_ZONE = ZoneId.of("America/Lima");
    private final Mapa2dService mapa;

    public Mapa2dRestController(Mapa2dService mapa) {
        this.mapa = mapa;
    }

    @PutMapping("/layout")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA')")
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.NO_CONTENT)
    public void saveLayout(@RequestBody LayoutRequest request) {
        mapa.saveLayout(request.espacios());
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA')")
    public MapaData get(
            @RequestParam(required = false) LocalDate fecha,
            @RequestParam(required = false) LocalTime hora,
            @AuthenticationPrincipal UserDetails user) {
        LocalDate requestedDate = fecha == null ? LocalDate.now(SCHOOL_ZONE) : fecha;
        LocalTime requestedTime = hora == null ? LocalTime.now(SCHOOL_ZONE).truncatedTo(ChronoUnit.MINUTES) : hora;
        return mapa.map(requestedDate, requestedTime, hora == null);
    }

    @GetMapping("/espacios/{id}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA')")
    public FichaEspacioDto space(
            @PathVariable String id,
            @RequestParam(required = false) LocalDate fecha,
            @AuthenticationPrincipal UserDetails user) {
        return mapa.space(id, fecha == null ? LocalDate.now(SCHOOL_ZONE) : fecha,
                user.getUsername(), role(user));
    }

    @GetMapping("/docentes/{id}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA')")
    public FichaDocenteDto teacher(
            @PathVariable String id,
            @RequestParam(required = false) LocalDate fecha,
            @AuthenticationPrincipal UserDetails user) {
        return mapa.teacher(id, fecha == null ? LocalDate.now(SCHOOL_ZONE) : fecha,
                user.getUsername(), role(user));
    }

    private String role(UserDetails user) {
        return user.getAuthorities().stream()
                .map(authority -> authority.getAuthority().replaceFirst("^ROLE_", ""))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("La cuenta autenticada no tiene un rol."));
    }

    public record LayoutRequest(List<MapaLayoutItem> espacios) {
    }
}
