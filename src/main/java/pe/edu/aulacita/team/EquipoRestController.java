package pe.edu.aulacita.team;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;
import pe.edu.aulacita.appointments.AppointmentDtos;
import pe.edu.aulacita.appointments.AppointmentException;
import pe.edu.aulacita.team.EquipoDtos.*;

import java.time.LocalDate;
import java.util.List;

import static pe.edu.aulacita.appointments.AppointmentDtos.*;

@RestController
@RequestMapping("/api/equipo")
@PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR')")
public class EquipoRestController {
    private final EquipoService equipo;

    public EquipoRestController(EquipoService equipo) {
        this.equipo = equipo;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR')")
    public EquipoData data(@AuthenticationPrincipal UserDetails user,
                           @RequestParam(required = false) String rol,
                           @RequestParam(required = false) String nivel) {
        return equipo.data(role(user), rol, nivel, user.getUsername());
    }

    @GetMapping("/capacidad")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR')")
    public Capacity capacity(@RequestParam LocalDate desde, @RequestParam LocalDate hasta,
                             @RequestParam(required = false) String nivel,
                             @AuthenticationPrincipal UserDetails user) {
        return new Capacity(desde, hasta, equipo.directory(role(user), "Docente", nivel, desde, hasta));
    }

    @GetMapping("/docentes/{id}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR')")
    public MemberDetail detail(@PathVariable int id, @AuthenticationPrincipal UserDetails user) {
        return equipo.detail(id, role(user));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR')")
    public CreateMemberResponse create(@Valid @RequestBody MemberInput input,
                                       @AuthenticationPrincipal UserDetails user) {
        return equipo.create(role(user), input);
    }

    @PutMapping("/{userId}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR')")
    public Member update(@PathVariable int userId, @Valid @RequestBody MemberUpdate input,
                         @AuthenticationPrincipal UserDetails user) {
        return equipo.update(role(user), user.getUsername(), userId, input);
    }

    @GetMapping("/docentes/{id}/disponibilidades")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR')")
    public List<AvailabilityView> availability(@PathVariable int id, @AuthenticationPrincipal UserDetails user) {
        return equipo.availability(id, role(user));
    }

    @PostMapping("/docentes/{id}/disponibilidades")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR')")
    public AvailabilityView createAvailability(@PathVariable int id,
            @Valid @RequestBody AvailabilityRequest request, @AuthenticationPrincipal UserDetails user) {
        return equipo.createAvailability(user.getUsername(), role(user), id, request);
    }

    @PutMapping("/disponibilidades/{id}")
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR')")
    public AvailabilityView updateAvailability(@PathVariable int id,
            @Valid @RequestBody AvailabilityUpdateRequest request, @AuthenticationPrincipal UserDetails user) {
        return equipo.updateAvailability(user.getUsername(), role(user), id, request);
    }

    @DeleteMapping("/disponibilidades/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('ADMINISTRADOR','SUPERADMINISTRADOR')")
    public void deactivateAvailability(@PathVariable int id, @AuthenticationPrincipal UserDetails user) {
        equipo.deactivateAvailability(user.getUsername(), role(user), id);
    }

    private static String role(UserDetails user) {
        return user.getAuthorities().stream()
                .map(authority -> authority.getAuthority().replaceFirst("^ROLE_", ""))
                .findFirst()
                .orElseThrow(() -> new AppointmentException(HttpStatus.FORBIDDEN, "La cuenta no tiene un rol."));
    }
}
