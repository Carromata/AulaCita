package pe.edu.aulacita.calendar;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.LocalTime;
import java.util.List;

public final class CalendarioDtos {
    private CalendarioDtos() {
    }

    public record EventoInput(
            @NotBlank @Size(max = 160) String titulo,
            @Size(max = 1000) String descripcion,
            @NotNull OffsetDateTime inicio,
            @NotNull OffsetDateTime fin,
            boolean todoElDia,
            @NotBlank String visibilidad,
            String version) {
    }

    public record EventoDto(String id, String titulo, String descripcion, OffsetDateTime inicio,
                            OffsetDateTime fin, boolean todoElDia, String visibilidad,
                            String version, List<String> accionesPermitidas) {
    }

    public record CitaCalendario(String id, String codigo, String docenteId, String docente,
                                 String estudiante, LocalDate fecha, LocalTime horaInicio,
                                 LocalTime horaFin, String modalidad, String estado) {
    }

    public record PlazoSeguimiento(String id, String titulo, String estudiante,
                                   LocalDate fechaLimite, String estado) {
    }

    public record DocenteOption(int id, String nombre) {
    }

    public record CalendarioItem(String id, String tipo, String titulo, String inicio, String fin,
                                 boolean todoElDia, String citaId, String estado,
                                 List<String> accionesPermitidas) {
    }

    public record CalendarioData(LocalDate desde, LocalDate hasta, List<CitaCalendario> citas,
                                 List<EventoDto> eventos, List<PlazoSeguimiento> plazos,
                                 List<CalendarioItem> items, List<CalendarioItem> hoy,
                                 List<CalendarioItem> proximosPlazos) {
    }
}
