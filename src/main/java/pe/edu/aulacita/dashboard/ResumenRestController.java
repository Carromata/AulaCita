package pe.edu.aulacita.dashboard;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.aulacita.espacios.Mapa2dService;

import java.time.LocalDate;
import java.time.ZoneId;

@RestController
@RequestMapping("/api/resumen")
public class ResumenRestController {
    private static final ZoneId SCHOOL_ZONE = ZoneId.of("America/Lima");

    private final ResumenService resumen;
    private final Mapa2dService mapa;

    public ResumenRestController(ResumenService resumen, Mapa2dService mapa) {
        this.resumen = resumen;
        this.mapa = mapa;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA','DOCENTE','APODERADO')")
    public ResumenData get(
            @RequestParam(required = false) LocalDate fecha,
            @AuthenticationPrincipal UserDetails user) {
        LocalDate requestedDate = fecha == null ? LocalDate.now(SCHOOL_ZONE) : fecha;
        String role = user.getAuthorities().stream()
                .map(authority -> authority.getAuthority().replaceFirst("^ROLE_", ""))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("La cuenta autenticada no tiene un rol."));
        return resumen.get(requestedDate, user.getUsername(), role, mapa);
    }

    @PostMapping("/siguiente-cita/posponer")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR','SECRETARIA','DOCENTE','APODERADO')")
    public OcultarCitaResponse postpone(
            @Valid @RequestBody PosponerCitaRequest request,
            @AuthenticationPrincipal UserDetails user) {
        String role = user.getAuthorities().stream()
                .map(authority -> authority.getAuthority().replaceFirst("^ROLE_", ""))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("La cuenta autenticada no tiene un rol."));
        return resumen.postpone(user.getUsername(), role, request);
    }

    public record PosponerCitaRequest(
            @NotBlank String citaId,
            @Min(1) @Max(1440) int minutos) {
    }

    public record OcultarCitaResponse(java.time.OffsetDateTime ocultaHasta) {
    }
}
